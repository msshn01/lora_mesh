/* meshsim — LoRa mesh firmware'ini bilgisayarda çok kartlı çalıştıran simülatör.
 *
 * Firmware (experiments/03-blink-lora/main/blink_example_main.c) DEĞİŞTİRİLMEDEN derlenir ve
 * her kart için ayrı bir kopya (dylib) yüklenir: her kartın kendi global değişkenleri olur.
 * Kartlar ayrı iş parçacıklarında çalışır ama aynı anda yalnızca biri koşar; zaman sanaldır
 * (vTaskDelay zamanı ilerletir). Böylece saatlerce süren senaryolar saniyeler içinde biter
 * ve sonuçlar tekrarlanabilir (rastgelelik tohumla belirlenir).
 *
 * Sahte donanım:
 *   - SX1278: SPI yazmaçları (FIFO, OpMode, IRQ, CAD, RSSI). Yayın süresi Semtech formülüyle.
 *     Menzil = kartlar arası mesafe <= SIM_RANGE_M. Aynı alıcıda üst üste binen iki yayın çarpışır
 *     (ikisi de kaybolur). Kendisi yayın yapan kart o sırada duyamaz (yarı çift yönlü).
 *     İsteğe bağlı rastgele paket kaybı.
 *   - NimBLE: telefon bağlanır, bildirime abone olur, satır yazar; kartın bildirimleri telefonun
 *     günlüğüne düşer. Bildirim ATT_MTU'dan (247-3) uzunsa hata sayılır.
 *   - NVS: kart başına bellekte anahtar/değer. Ekran: son çizilen satırlar tutulur.
 */
#include "sim.h"
#include <CommonCrypto/CommonDigest.h>
#include <dlfcn.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdlib.h>
#include <unistd.h>

// ===================================================================== genel durum

simnode_t g_nodes[SIM_MAX_NODES];
int g_node_count;
simphone_t g_phones[SIM_MAX_PHONES];
int g_phone_count;
int64_t g_now_us;
double g_range_m = 650.0;
double g_loss = 0.0;
uint64_t g_seed = 1;
int g_verbose = 0;
int g_errors;                    // simülatörün yakaladığı protokol hataları (MTU aşımı vb.)

static __thread simnode_t *cur;  // şu an kodu çalışan kart
static __thread int t_gen;       // bu iş parçacığının kart nesli (yeniden başlatmada eskisi durur)
static pthread_cond_t dead_cv = PTHREAD_COND_INITIALIZER;
static pthread_mutex_t M = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t main_cv = PTHREAD_COND_INITIALIZER;
static simnode_t *running;
static char g_dylib[512];

struct ble_hs_cfg_t ble_hs_cfg;

// Yayın listesi (radyo ortamı)
typedef struct {
    int from;
    int64_t start, end;
    int len;
    uint8_t data[256];
    bool done;
} sim_tx_t;
#define SIM_MAX_TX 20000
static sim_tx_t g_tx[SIM_MAX_TX];
static int g_tx_count;
static int g_tx_first_open;     // bundan öncekiler bitti

static uint64_t g_rng = 88172645463325252ull;
static uint64_t rng_next(uint64_t *s)
{
    uint64_t x = *s;
    x ^= x << 13; x ^= x >> 7; x ^= x << 17;
    return *s = x;
}
double sim_rand01(void) { return (rng_next(&g_rng) >> 11) * (1.0 / 9007199254740992.0); }

// ===================================================================== yardımcılar

double sim_dist(const simnode_t *a, const simnode_t *b)
{
    double dx = a->x - b->x, dy = a->y - b->y;
    return sqrt(dx * dx + dy * dy);
}

static bool audible(const simnode_t *rx, int from)
{
    const simnode_t *tx = &g_nodes[from];
    return rx != tx && tx->alive && rx->alive && sim_dist(rx, tx) <= g_range_m;
}

// Firmware'deki formülün aynısı (SF8, BW125, CR4/5, önsöz 8, CRC açık)
static int64_t airtime_us(int len)
{
    const int sf = 8, cr = 1, pre = 8;
    const int64_t tsym = ((int64_t)1 << sf) * 1000000LL / 125000;
    int num = 8 * len - 4 * sf + 28 + 16, den = 4 * sf;
    int c = num > 0 ? (num + den - 1) / den : 0;
    int payload_sym = 8 + c * (cr + 4);
    return (pre * 4 + 17) * tsym / 4 + payload_sym * tsym;
}

FILE *g_trace;                   // görsel simülasyon için olay dosyası (TRACE=dosya)

static void trace_text(const char *kind, int node, const char *text)
{
    fprintf(g_trace, "{\"t\":%.4f,\"n\":%d,\"k\":\"%s\",\"m\":\"", g_now_us / 1e6, node, kind);
    for (const char *c = text; *c; c++) {
        if (*c == '"' || *c == '\\') fputc('\\', g_trace);
        if ((unsigned char)*c >= 32) fputc(*c, g_trace);
    }
    fputs("\"}\n", g_trace);
}

void sim_trace_event(const char *kind, int node, const char *text)
{
    if (g_trace) trace_text(kind, node, text);
}

void sim_log(char level, const char *tag, const char *fmt, ...)
{
    simnode_t *n = cur;
    if (n == NULL || n->log == NULL) return;
    char buf[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    fprintf(n->log, "[%9.3f] %c %s\n", g_now_us / 1e6, level, buf);
    if (level == 'E') n->log_errors++;
    if (g_trace) {
        if (!strncmp(buf, "TX ", 3)) trace_text("tx", n->idx, buf);
        else if (strstr(buf, "susuyorum") || strstr(buf, "serit disindayim")) trace_text("sil", n->idx, buf);
        else if (strstr(buf, "kopyam iptal")) trace_text("can", n->idx, buf);
        else if (strstr(buf, "saklandi (") || strstr(buf, "yonlendiriliyor") || strstr(buf, "kayit aktarilacak"))
            trace_text("note", n->idx, buf);
    }
}

// ===================================================================== zaman ve görevler

int64_t esp_timer_get_time(void) { return g_now_us; }

// Kart "uyur": zaman ilerler, sıra başka karta geçer
void vTaskDelay(TickType_t ticks)
{
    simnode_t *n = cur;
    int64_t us = (int64_t)ticks * 1000;
    if (us < 200) us = 200;                          // 0 ms döngüleri bile zamanı ilerletsin
    n->wake_us = g_now_us + us;
    running = NULL;
    pthread_cond_signal(&main_cv);
    while (running != n) pthread_cond_wait(&n->cv, &M);
    if (n->gen != t_gen) {
        // Kart yeniden başlatıldı: bu eski iş parçacığı bir daha hiç çalışmaz
        for (;;) pthread_cond_wait(&dead_cv, &M);
    }
}

static void *node_thread(void *arg)
{
    simnode_t *n = arg;
    pthread_mutex_lock(&M);
    cur = n;
    t_gen = n->gen;
    while (running != n) pthread_cond_wait(&n->cv, &M);
    n->app_main();                                   // hiç dönmez
    return NULL;
}

// Bitmiş yayınları alıcılara dağıtır
static void radio_process(int64_t t)
{
    for (int i = g_tx_first_open; i < g_tx_count; i++) {
        sim_tx_t *tx = &g_tx[i];
        if (tx->done || tx->end > t) continue;
        tx->done = true;
        for (int r = 0; r < g_node_count; r++) {
            simnode_t *rx = &g_nodes[r];
            if (!audible(rx, tx->from)) continue;
            // Alıcı o sırada yayın yaptı mı ya da başka bir duyulan yayınla çakıştı mı?
            bool lost = false;
            for (int j = g_tx_first_open; j < g_tx_count && !lost; j++) {
                if (j == i) continue;
                sim_tx_t *o = &g_tx[j];
                if (o->end <= tx->start || o->start >= tx->end) continue;
                if (o->from == r) { lost = true; rx->stat_halfduplex_loss++; }
                else if (audible(rx, o->from)) { lost = true; rx->stat_collisions++; }
            }
            if (!lost && g_loss > 0 && sim_rand01() < g_loss) { lost = true; rx->stat_random_loss++; }
            if (lost) continue;
            if (rx->irq & 0x40) rx->stat_overrun++;   // okunmamış paketin üstüne yazıldı
            memcpy(rx->fifo, tx->data, tx->len);
            rx->rx_len = tx->len;
            rx->irq |= 0x40;                          // RX_DONE
            rx->stat_rx++;
        }
    }
    while (g_tx_first_open < g_tx_count && g_tx[g_tx_first_open].done &&
           g_tx[g_tx_first_open].end + 2000000 < t) {
        g_tx_first_open++;
    }
    if (g_tx_first_open > SIM_MAX_TX / 2) {          // biten eski yayınları at, yer aç
        memmove(g_tx, g_tx + g_tx_first_open, (g_tx_count - g_tx_first_open) * sizeof(sim_tx_t));
        g_tx_count -= g_tx_first_open;
        g_tx_first_open = 0;
    }
}

// Sanal zamanı T'ye kadar ilerletir
void sim_run_until(int64_t T)
{
    while (1) {
        simnode_t *best = NULL;
        for (int i = 0; i < g_node_count; i++) {
            simnode_t *n = &g_nodes[i];
            if (!n->alive || !n->started) continue;
            if (best == NULL || n->wake_us < best->wake_us) best = n;
        }
        if (best == NULL || best->wake_us > T) {
            if (T > g_now_us) g_now_us = T;
            radio_process(g_now_us);
            return;
        }
        if (best->wake_us > g_now_us) g_now_us = best->wake_us;
        radio_process(g_now_us);
        running = best;
        pthread_cond_broadcast(&best->cv);   // yeniden başlatılmış kartta eski iş parçacığı da uyanır, kendini durdurur
        while (running != NULL) pthread_cond_wait(&main_cv, &M);
    }
}

void sim_run_for(double sec) { sim_run_until(g_now_us + (int64_t)(sec * 1e6)); }

// ===================================================================== kurulum

void sim_init(const char *dylib, uint64_t seed)
{
    snprintf(g_dylib, sizeof(g_dylib), "%s", dylib);
    g_seed = seed;
    g_rng = 88172645463325252ull ^ (seed * 0x9E3779B97F4A7C15ull);
    pthread_mutex_lock(&M);
    mkdir("build/logs", 0755);
}

// Metre -> mikro-derece (Malatya merkezi civarında, rehber dikdörtgeninin içinde)
#define BASE_LAT 38.350000
#define BASE_LON 38.300000
static int32_t y_to_lat(double y) { return (int32_t)llround((BASE_LAT + y / 111320.0) * 1e6); }
static int32_t x_to_lon(double x) { return (int32_t)llround((BASE_LON + x / (111320.0 * cos(BASE_LAT * M_PI / 180))) * 1e6); }

simnode_t *sim_add_node(double x, double y, bool with_location)
{
    int i = g_node_count++;
    simnode_t *n = &g_nodes[i];
    memset(n, 0, sizeof(*n));
    n->idx = i;
    n->x = x; n->y = y;
    n->alive = true;
    n->gpio0 = 1;
    n->lat = y_to_lat(y);
    n->lon = x_to_lon(x);
    n->mac[0] = 0x24; n->mac[1] = 0x0A; n->mac[2] = 0xC4; n->mac[3] = 0x5E;
    n->mac[4] = (uint8_t)(i >> 8); n->mac[5] = (uint8_t)(i + 1);
    n->rng = 0x12345678ull + (uint64_t)i * 7919 + g_seed * 104729;
    pthread_cond_init(&n->cv, NULL);
    if (with_location) {
        sim_nvs_set(n, "lat", &n->lat, 4, 'i');
        sim_nvs_set(n, "lon", &n->lon, 4, 'i');
    }
    return n;
}

void sim_start_nodes(void)
{
    for (int i = 0; i < g_node_count; i++) {
        simnode_t *n = &g_nodes[i];
        if (n->started) continue;
        // Her kart için dylib'in ayrı bir kopyası: global değişkenler kart başına ayrı olsun
        char path[600], logp[300];
        snprintf(path, sizeof(path), "build/node_copy_%d.dylib", i);
        char cmd[1300];
        snprintf(cmd, sizeof(cmd), "rm -f '%s' && cp '%s' '%s'", path, g_dylib, path);   // üstüne yazmak macOS imza önbelleğini bozar
        if (system(cmd) != 0) { fprintf(stderr, "kopya olmadi\n"); exit(2); }
        n->lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
        if (!n->lib) { fprintf(stderr, "dlopen: %s\n", dlerror()); exit(2); }
        n->app_main = (void (*)(void))dlsym(n->lib, "app_main");
        snprintf(logp, sizeof(logp), "build/logs/node%02d.log", i);
        n->log = fopen(logp, "w");
        setvbuf(n->log, NULL, _IOFBF, 1 << 16);
        n->wake_us = g_now_us + 1000 + i * 37000;    // açılışlar biraz kaysın
        n->started = true;
        pthread_create(&n->th, NULL, node_thread, n);
    }
}

// Kart kapanır (pil bitti) / tekrar açılmaz: basit tutuyoruz
void sim_kill(simnode_t *n) { n->alive = false; }

// Kart kapanıp açılır: RAM (bütün global değişkenler) sıfırlanır, NVS kalır. Bağlı telefonlar düşer.
void sim_reboot(simnode_t *n)
{
    for (int i = 0; i < g_phone_count; i++) {
        if (g_phones[i].connected && g_phones[i].node == n->idx) g_phones[i].connected = false;
    }
    n->gen++;
    memset(n->regs, 0, sizeof(n->regs));
    memset(n->fifo, 0, sizeof(n->fifo));
    n->fifo_ptr = 0; n->irq = 0; n->mode = 0; n->rx_len = 0; n->tx_end = 0;
    n->gap_cb = NULL; n->access_cb = NULL;
    char path[600], cmd[1300];
    snprintf(path, sizeof(path), "build/node_copy_%d_g%d.dylib", n->idx, n->gen);
    snprintf(cmd, sizeof(cmd), "rm -f '%s' && cp '%s' '%s'", path, g_dylib, path);   // üstüne yazmak macOS imza önbelleğini bozar
    if (system(cmd) != 0) { fprintf(stderr, "kopya olmadi\n"); exit(2); }
    n->lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!n->lib) { fprintf(stderr, "dlopen: %s\n", dlerror()); exit(2); }
    n->app_main = (void (*)(void))dlsym(n->lib, "app_main");
    fprintf(n->log, "==== YENIDEN BASLATILDI (nesil %d) ====\n", n->gen);
    n->wake_us = g_now_us + 1000;
    n->alive = true;
    pthread_create(&n->th, NULL, node_thread, n);
}

// ===================================================================== rastgele / MAC

uint32_t esp_random(void) { return (uint32_t)rng_next(&cur->rng); }
void esp_fill_random(void *buf, size_t len)
{
    uint8_t *b = buf;
    for (size_t i = 0; i < len; i++) b[i] = (uint8_t)rng_next(&cur->rng);
}
esp_err_t esp_read_mac(uint8_t *mac, int type) { (void)type; memcpy(mac, cur->mac, 6); return ESP_OK; }

// ===================================================================== kuyruk

struct sim_queue { int len, size, head, count; uint8_t *buf; };
QueueHandle_t xQueueCreate(int len, int item_size)
{
    struct sim_queue *q = calloc(1, sizeof(*q));
    q->len = len; q->size = item_size;
    q->buf = calloc(len, item_size);
    return q;
}
int xQueueSend(QueueHandle_t q, const void *item, TickType_t wait)
{
    (void)wait;
    if (q->count >= q->len) { if (cur) cur->stat_bleq_drop++; return pdFALSE; }
    memcpy(q->buf + ((q->head + q->count) % q->len) * q->size, item, q->size);
    q->count++;
    return pdTRUE;
}
int xQueueReceive(QueueHandle_t q, void *item, TickType_t wait)
{
    (void)wait;
    if (q->count == 0) return pdFALSE;
    memcpy(item, q->buf + q->head * q->size, q->size);
    q->head = (q->head + 1) % q->len;
    q->count--;
    return pdTRUE;
}

// ===================================================================== GPIO

esp_err_t gpio_config(const gpio_config_t *c) { (void)c; return ESP_OK; }
esp_err_t gpio_reset_pin(int pin) { (void)pin; return ESP_OK; }
esp_err_t gpio_set_direction(int pin, int mode) { (void)pin; (void)mode; return ESP_OK; }
esp_err_t gpio_set_level(int pin, int level) { (void)pin; (void)level; return ESP_OK; }
int gpio_get_level(int pin) { return pin == 0 ? cur->gpio0 : 1; }

// ===================================================================== SX1278 (SPI yazmaçları)

#define R_FIFO 0x00
#define R_OPMODE 0x01
#define R_FIFOPTR 0x0D
#define R_RXCUR 0x10
#define R_IRQ 0x12
#define R_RXNB 0x13
#define R_MODEMSTAT 0x18
#define R_SNR 0x19
#define R_RSSI 0x1A
#define R_PAYLEN 0x22
#define R_WIDEBAND 0x2C
#define R_VERSION 0x42

static bool someone_audible_now(simnode_t *n)
{
    for (int i = g_tx_first_open; i < g_tx_count; i++) {
        sim_tx_t *t = &g_tx[i];
        if (t->start <= g_now_us && g_now_us < t->end && t->from != n->idx && audible(n, t->from)) return true;
    }
    return false;
}

static void reg_write(simnode_t *n, uint8_t r, uint8_t v)
{
    switch (r) {
    case R_FIFO:
        n->fifo[n->fifo_ptr++ & 0xFF] = v;
        break;
    case R_FIFOPTR:
        n->fifo_ptr = v;
        break;
    case R_IRQ:
        n->irq &= (uint8_t)~v;
        break;
    case R_OPMODE:
        n->mode = v;
        if (v == 0x83) {                              // TX
            if (g_tx_count >= SIM_MAX_TX) { fprintf(stderr, "yayin tablosu doldu\n"); exit(3); }
            sim_tx_t *t = &g_tx[g_tx_count++];
            t->from = n->idx;
            t->len = n->regs[R_PAYLEN];
            memcpy(t->data, n->fifo, t->len);
            t->start = g_now_us;
            t->end = g_now_us + airtime_us(t->len);
            t->done = false;
            n->tx_end = t->end;
            n->stat_tx++;
            n->stat_airtime_us += t->end - t->start;
            if (t->len < 71 && t->len != 26) g_errors++, fprintf(stderr, "beklenmeyen paket boyu %d\n", t->len);
        } else if (v == 0x87) {                       // CAD
            n->irq |= 0x04 | (someone_audible_now(n) ? 0x01 : 0);
            n->stat_cad++;
            if (n->irq & 0x01) n->stat_cad_busy++;
        }
        break;
    default:
        n->regs[r] = v;
    }
}

static uint8_t reg_read(simnode_t *n, uint8_t r)
{
    switch (r) {
    case R_VERSION: return 0x12;
    case R_FIFO: return n->fifo[n->fifo_ptr++ & 0xFF];
    case R_IRQ:
        if (n->mode == 0x83 && g_now_us >= n->tx_end) {
            n->irq |= 0x08;                           // TX_DONE
            n->mode = 0x81;
        }
        return n->irq;
    case R_RXNB: return (uint8_t)n->rx_len;
    case R_RXCUR: return 0;
    case R_MODEMSTAT: return (n->mode == 0x85 && someone_audible_now(n)) ? 0x0B : 0;
    case R_RSSI: return 74;                           // -90 dBm
    case R_SNR: return 28;                            // 7 dB
    case R_WIDEBAND: return (uint8_t)rng_next(&n->rng);
    default: return n->regs[r];
    }
}

esp_err_t spi_bus_initialize(int host, const spi_bus_config_t *c, int dma) { (void)host; (void)c; (void)dma; return ESP_OK; }
esp_err_t spi_bus_add_device(int host, const spi_device_interface_config_t *c, spi_device_handle_t *h)
{
    (void)host; (void)c;
    *h = (spi_device_handle_t)(intptr_t)1;
    return ESP_OK;
}
esp_err_t spi_device_polling_transmit(spi_device_handle_t h, spi_transaction_t *t)
{
    (void)h;
    simnode_t *n = cur;
    if (t->flags & SPI_TRANS_USE_TXDATA) {
        uint8_t reg = t->tx_data[0];
        if (reg & 0x80) reg_write(n, reg & 0x7F, t->tx_data[1]);
        else t->rx_data[1] = reg_read(n, reg);
    } else {
        const uint8_t *b = t->tx_buffer;
        int bytes = (int)(t->length / 8);
        uint8_t reg = b[0] & 0x7F;
        for (int i = 1; i < bytes; i++) reg_write(n, reg, b[i]);
    }
    return ESP_OK;
}

// ===================================================================== ekran

esp_err_t i2c_new_master_bus(const i2c_master_bus_config_t *c, i2c_master_bus_handle_t *h) { (void)c; *h = NULL; return ESP_OK; }
esp_err_t ssd1306_new_i2c(const ssd1306_config_t *c, ssd1306_handle_t *h) { (void)c; *h = NULL; return ESP_OK; }
void ssd1306_clear(ssd1306_handle_t h) { (void)h; memset(cur->disp, 0, sizeof(cur->disp)); }
void ssd1306_draw_text(ssd1306_handle_t h, int x, int y, const char *text, bool on)
{
    (void)h; (void)x; (void)on;
    int line = y / 12;
    if (line > 4) line = 4;
    snprintf(cur->disp[line], sizeof(cur->disp[line]), "%s", text);
}
void ssd1306_display(ssd1306_handle_t h) { (void)h; }

// ===================================================================== NVS

static simkv_t *kv_find(simnode_t *n, const char *k)
{
    for (int i = 0; i < n->kv_count; i++) if (strcmp(n->kv[i].key, k) == 0) return &n->kv[i];
    return NULL;
}
void sim_nvs_set(simnode_t *n, const char *k, const void *v, size_t len, char type)
{
    simkv_t *e = kv_find(n, k);
    if (!e) {
        if (n->kv_count >= SIM_MAX_KV) { fprintf(stderr, "NVS dolu\n"); exit(4); }
        e = &n->kv[n->kv_count++];
        snprintf(e->key, sizeof(e->key), "%s", k);
    }
    if (len > sizeof(e->data)) { fprintf(stderr, "NVS degeri buyuk: %s %zu\n", k, len); exit(4); }
    memcpy(e->data, v, len);
    e->len = len;
    e->type = type;
    n->nvs_writes++;
    n->nvs_bytes += len;
}
esp_err_t nvs_flash_init(void) { return ESP_OK; }
esp_err_t nvs_flash_erase(void) { cur->kv_count = 0; return ESP_OK; }
esp_err_t nvs_open(const char *ns, int mode, nvs_handle_t *h)
{
    (void)ns; (void)mode;
    *h = 1;
    if (mode == NVS_READONLY && cur->kv_count == 0) return ESP_ERR_NVS_NOT_FOUND;
    return ESP_OK;
}
void nvs_close(nvs_handle_t h) { (void)h; }
esp_err_t nvs_commit(nvs_handle_t h) { (void)h; return ESP_OK; }
static esp_err_t get_fixed(const char *k, void *v, size_t len)
{
    simkv_t *e = kv_find(cur, k);
    if (!e) return ESP_ERR_NVS_NOT_FOUND;
    memcpy(v, e->data, len);
    return ESP_OK;
}
esp_err_t nvs_get_i32(nvs_handle_t h, const char *k, int32_t *v) { (void)h; return get_fixed(k, v, 4); }
esp_err_t nvs_get_u32(nvs_handle_t h, const char *k, uint32_t *v) { (void)h; return get_fixed(k, v, 4); }
esp_err_t nvs_get_blob(nvs_handle_t h, const char *k, void *v, size_t *len)
{
    (void)h;
    simkv_t *e = kv_find(cur, k);
    if (!e) return ESP_ERR_NVS_NOT_FOUND;
    if (v == NULL) { *len = e->len; return ESP_OK; }
    if (*len < e->len) return 0x110c;                 // ESP_ERR_NVS_INVALID_LENGTH
    memcpy(v, e->data, e->len);
    *len = e->len;
    return ESP_OK;
}
esp_err_t nvs_get_str(nvs_handle_t h, const char *k, char *v, size_t *len)
{
    (void)h;
    simkv_t *e = kv_find(cur, k);
    if (!e) return ESP_ERR_NVS_NOT_FOUND;
    if (*len < e->len) return 0x110c;
    memcpy(v, e->data, e->len);
    *len = e->len;
    return ESP_OK;
}
esp_err_t nvs_set_i32(nvs_handle_t h, const char *k, int32_t v) { (void)h; sim_nvs_set(cur, k, &v, 4, 'i'); return ESP_OK; }
esp_err_t nvs_set_u32(nvs_handle_t h, const char *k, uint32_t v) { (void)h; sim_nvs_set(cur, k, &v, 4, 'u'); return ESP_OK; }
esp_err_t nvs_set_blob(nvs_handle_t h, const char *k, const void *v, size_t len) { (void)h; sim_nvs_set(cur, k, v, len, 'b'); return ESP_OK; }
esp_err_t nvs_set_str(nvs_handle_t h, const char *k, const char *v) { (void)h; sim_nvs_set(cur, k, v, strlen(v) + 1, 's'); return ESP_OK; }
esp_err_t nvs_erase_key(nvs_handle_t h, const char *k)
{
    (void)h;
    simkv_t *e = kv_find(cur, k);
    if (!e) return ESP_ERR_NVS_NOT_FOUND;
    *e = cur->kv[--cur->kv_count];
    return ESP_OK;
}

// ===================================================================== SHA-256

psa_status_t psa_crypto_init(void) { return 0; }
psa_status_t psa_hash_setup(psa_hash_operation_t *op, psa_algorithm_t alg)
{
    (void)alg;
    CC_SHA256_Init((CC_SHA256_CTX *)op->ctx);
    op->started = 1;
    return 0;
}
psa_status_t psa_hash_update(psa_hash_operation_t *op, const uint8_t *in, size_t len)
{
    CC_SHA256_Update((CC_SHA256_CTX *)op->ctx, in, (CC_LONG)len);
    return 0;
}
psa_status_t psa_hash_finish(psa_hash_operation_t *op, uint8_t *out, size_t size, size_t *len)
{
    (void)size;
    CC_SHA256_Final(out, (CC_SHA256_CTX *)op->ctx);
    *len = 32;
    return 0;
}
void sim_sha256(const void *a, size_t alen, const void *b, size_t blen, uint8_t out[32])
{
    CC_SHA256_CTX c;
    CC_SHA256_Init(&c);
    CC_SHA256_Update(&c, a, (CC_LONG)alen);
    CC_SHA256_Update(&c, b, (CC_LONG)blen);
    CC_SHA256_Final(out, &c);
}

// ===================================================================== NimBLE

struct os_mbuf *ble_hs_mbuf_from_flat(const void *buf, uint16_t len)
{
    static struct os_mbuf pool[64];
    static int next;
    struct os_mbuf *m = &pool[next++ % 64];
    if (len > sizeof(m->data)) len = sizeof(m->data);
    memcpy(m->data, buf, len);
    m->len = len;
    return m;
}
int ble_hs_mbuf_to_flat(const struct os_mbuf *om, void *flat, uint16_t max_len, uint16_t *out_len)
{
    uint16_t n = om->len < max_len ? om->len : max_len;
    memcpy(flat, om->data, n);
    *out_len = n;
    return om->len > max_len ? 1 : 0;                 // BLE_HS_EMSGSIZE
}

static simphone_t *phone_by_conn(simnode_t *n, uint16_t conn)
{
    for (int i = 0; i < g_phone_count; i++) {
        simphone_t *p = &g_phones[i];
        if (p->connected && p->node == n->idx && p->conn == conn) return p;
    }
    return NULL;
}

static void phone_add_line(simphone_t *p, const char *line)
{
    if (p->nlines >= SIM_MAX_LINES) return;
    snprintf(p->lines[p->nlines], sizeof(p->lines[0]), "%s", line);
    p->line_us[p->nlines] = g_now_us;
    p->nlines++;
    if (g_verbose) printf("  [%8.3f] %s <- %s\n", g_now_us / 1e6, p->label, line);
}

int ble_gatts_notify_custom(uint16_t conn, uint16_t handle, struct os_mbuf *om)
{
    simnode_t *n = cur;
    if (handle != 42) { g_errors++; fprintf(stderr, "notify: yanlis karakteristik\n"); }
    simphone_t *p = phone_by_conn(n, conn);
    if (p == NULL) return 1;                          // BLE_HS_ENOTCONN
    if (om->len > 244) {
        g_errors++;
        fprintf(stderr, "HATA: bildirim MTU'yu asiyor (%u bayt): %.60s\n", om->len, om->data);
    }
    for (int i = 0; i < om->len; i++) {
        char c = (char)om->data[i];
        if (c == '\n') {
            p->partial[p->partial_len] = '\0';
            phone_add_line(p, p->partial);
            p->partial_len = 0;
        } else if (p->partial_len < (int)sizeof(p->partial) - 1) {
            p->partial[p->partial_len++] = c;
        }
    }
    return 0;
}
int ble_gap_adv_set_fields(const struct ble_hs_adv_fields *f)
{
    // Reklam paketi 31 bayta sığmalı: bayraklar 3 + ad (2+n) + üretici verisi (2+n)
    int size = 3 + 2 + f->name_len + 2 + f->mfg_data_len;
    if (size > 31) { g_errors++; fprintf(stderr, "HATA: reklam 31 bayti asiyor (%d)\n", size); }
    return 0;
}
int ble_gap_adv_start(uint8_t own_addr_type, const void *direct, int32_t duration,
                      const struct ble_gap_adv_params *p, ble_gap_event_fn *cb, void *arg)
{
    (void)own_addr_type; (void)direct; (void)duration; (void)p; (void)arg;
    cur->gap_cb = cb;
    return 0;
}
int ble_gap_terminate(uint16_t conn, uint8_t reason)
{
    (void)reason;
    simphone_t *p = phone_by_conn(cur, conn);
    if (p) {
        p->connected = false;
        p->terminated_by_card++;
    }
    struct ble_gap_event ev = { .type = BLE_GAP_EVENT_DISCONNECT };
    ev.disconnect.conn.conn_handle = conn;
    cur->gap_cb(&ev, NULL);
    return 0;
}
int ble_hs_util_ensure_addr(int prefer_random) { (void)prefer_random; return 0; }
int ble_hs_id_infer_auto(int privacy, uint8_t *out) { (void)privacy; *out = 0; return 0; }
void nimble_port_run(void) {}
void nimble_port_freertos_deinit(void) {}
esp_err_t nimble_port_init(void) { return ESP_OK; }
void nimble_port_freertos_init(void (*task)(void *)) { (void)task; if (ble_hs_cfg.sync_cb) ble_hs_cfg.sync_cb(); }
void ble_svc_gap_init(void) {}
void ble_svc_gatt_init(void) {}
int ble_gatts_count_cfg(const struct ble_gatt_svc_def *defs) { (void)defs; return 0; }
int ble_gatts_add_svcs(const struct ble_gatt_svc_def *defs)
{
    cur->access_cb = defs[0].characteristics[0].access_cb;
    *defs[0].characteristics[1].val_handle = 42;
    return 0;
}
int ble_svc_gap_device_name_set(const char *name) { (void)name; return 0; }

// ===================================================================== telefon (test tarafı)

static uint16_t g_next_conn = 1;

simphone_t *sim_phone(const char *label, const char *user_hex, const char *nick)
{
    simphone_t *p = &g_phones[g_phone_count++];
    memset(p, 0, sizeof(*p));
    snprintf(p->label, sizeof(p->label), "%s", label);
    snprintf(p->user, sizeof(p->user), "%s", user_hex);
    snprintf(p->nick, sizeof(p->nick), "%s", nick);
    p->node = -1;
    return p;
}

static void with_node(simnode_t *n, void (*fn)(simnode_t *, void *), void *arg)
{
    simnode_t *saved = cur;
    cur = n;
    fn(n, arg);
    cur = saved;
}

static void do_connect(simnode_t *n, void *arg)
{
    simphone_t *p = arg;
    struct ble_gap_event ev = { .type = BLE_GAP_EVENT_CONNECT };
    ev.connect.status = 0;
    ev.connect.conn_handle = p->conn;
    n->gap_cb(&ev, NULL);
    struct ble_gap_event s = { .type = BLE_GAP_EVENT_SUBSCRIBE };
    s.subscribe.conn_handle = p->conn;
    s.subscribe.attr_handle = 42;
    s.subscribe.cur_notify = 1;
    n->gap_cb(&s, NULL);
}

void sim_phone_connect(simphone_t *p, simnode_t *n, bool hello)
{
    // Kart henüz açılmadıysa (BLE kaydı yok) açılana kadar zamanı ilerlet
    for (int i = 0; i < 200 && n->gap_cb == NULL; i++) sim_run_for(0.1);
    if (n->gap_cb == NULL) { fprintf(stderr, "kart %d acilmadi, telefon baglanamadi\n", n->idx); exit(3); }
    p->node = n->idx;
    p->conn = g_next_conn++;
    p->connected = true;
    p->partial_len = 0;
    with_node(n, do_connect, p);
    if (hello) {
        char line[64];
        snprintf(line, sizeof(line), "HELLO %s %s", p->user, p->nick);
        sim_phone_write(p, line);
    }
}

typedef struct { simphone_t *p; const char *data; int len; int rc; } write_arg_t;
static void do_write(simnode_t *n, void *arg)
{
    write_arg_t *w = arg;
    struct os_mbuf om;
    om.len = (uint16_t)w->len;
    memcpy(om.data, w->data, w->len);
    struct ble_gatt_access_ctxt ctxt = { .op = BLE_GATT_ACCESS_OP_WRITE_CHR, .om = &om };
    w->rc = n->access_cb(w->p->conn, 0, &ctxt, NULL);
}

// Telefon bir satır yazar. Uygulama satırı TEK yazmayla gönderiyor (MTU 247): aynısını yapıyoruz.
int sim_phone_write(simphone_t *p, const char *line)
{
    if (!p->connected) return -1;
    char buf[600];
    int len = snprintf(buf, sizeof(buf), "%s\n", line);
    write_arg_t w = { .p = p, .data = buf, .len = len };
    with_node(&g_nodes[p->node], do_write, &w);
    if (w.rc != 0) {
        g_errors++;
        fprintf(stderr, "HATA: kart yazmayi reddetti (%d bayt): %.50s\n", len, line);
    }
    if (g_verbose) printf("  [%8.3f] %s -> %s\n", g_now_us / 1e6, p->label, line);
    return w.rc;
}

static void do_disconnect(simnode_t *n, void *arg)
{
    simphone_t *p = arg;
    struct ble_gap_event ev = { .type = BLE_GAP_EVENT_DISCONNECT };
    ev.disconnect.conn.conn_handle = p->conn;
    n->gap_cb(&ev, NULL);
}

void sim_phone_disconnect(simphone_t *p)
{
    if (!p->connected) return;
    p->connected = false;
    with_node(&g_nodes[p->node], do_disconnect, p);
}

// "since" satırından sonra "needle" içeren ilk satır (yoksa -1)
int sim_phone_find(const simphone_t *p, int since, const char *needle)
{
    for (int i = since; i < p->nlines; i++) if (strstr(p->lines[i], needle)) return i;
    return -1;
}
int sim_phone_count(const simphone_t *p, int since, const char *needle)
{
    int c = 0;
    for (int i = since; i < p->nlines; i++) if (strstr(p->lines[i], needle)) c++;
    return c;
}

// Telefon satırı bekler (sanal zamanda): bulursa satır numarası, süre dolarsa -1
int sim_wait_line(const simphone_t *p, int since, const char *needle, double timeout_s)
{
    int64_t end = g_now_us + (int64_t)(timeout_s * 1e6);
    while (g_now_us < end) {
        int i = sim_phone_find(p, since, needle);
        if (i >= 0) return i;
        sim_run_until(g_now_us + 50000 < end ? g_now_us + 50000 : end);
    }
    return sim_phone_find(p, since, needle);
}

void sim_card_hex(const simnode_t *n, char out[13])
{
    snprintf(out, 13, "%02X%02X%02X%02X%02X%02X", n->mac[0], n->mac[1], n->mac[2], n->mac[3], n->mac[4], n->mac[5]);
}
void sim_loc_str(const simnode_t *n, char *out, int size)
{
    snprintf(out, size, "%.6f %.6f", n->lat / 1e6, n->lon / 1e6);
}

void sim_flush_logs(void)
{
    for (int i = 0; i < g_node_count; i++) if (g_nodes[i].log) fflush(g_nodes[i].log);
}

long sim_total_tx(void)
{
    long t = 0;
    for (int i = 0; i < g_node_count; i++) t += g_nodes[i].stat_tx;
    return t;
}
