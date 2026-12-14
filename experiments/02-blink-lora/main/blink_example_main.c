/* LoRa Mesh – telefon tetiklemeli mesh (06-mesh-ble)

   Üç karta da AYNI kod yüklenir. Bütün kartlar eşit birer DÜĞÜM:
     - LoRa'yı sürekli dinler.
     - Paketin hedefi bensem: mesajı ekrana yazar, göndericiye ONAY yollar.
     - Hedefi ben değilsem: aracı olur, paketi tekrar yayar.

   Telefon (BLE) hangi karta bağlanırsa o kart GÖNDEREN olur:
     - Telefon "SEND ..." komutu yollayınca kart mesajı LoRa ile yayınlar.
     - Sonucu (SENT / ACK / TIMEOUT) telefona geri bildirir.
   Sabit gönderen ya da sabit alıcı kart YOK.

   BLE (Nordic UART Service, NUS) ile telefon arasındaki komutlar (düz metin, '\n' ile biter):
     Telefon -> kart:
       HELLO                         -> bağlantı testi
       SEND <HEDEF_12HEX> <metin>    -> mesaj gönder (hedef/metin yoksa HAZIR değerler kullanılır)
     Kart -> telefon:
       ID <BENIM_12HEX>              -> HELLO cevabı
       SENT <MSGID> <HEDEF_12HEX>    -> mesaj havaya çıktı
       ACK <MSGID> <KIMDEN_12HEX> <ATLAMA>
       TIMEOUT <MSGID>
       MSG <KAYNAK_12HEX> <ATLAMA> <SON_AKTARAN_12HEX|-> <metin>
       ERR <aciklama>

   Karar sırası (her kart, her LoRa paketi için):
     0. (Masa testi) Hedef benim ama paket doğrudan geldi mi? -> evet: yok say
     1. (kaynak, mesaj no, tip) kuyrukta var mı?  -> evet: at
     2. Hedef ben miyim?
          tip 2 (ONAY)  -> "Mesaj gitti", telefona ACK
          tip 1 (MESAJ) -> mesajı göster, telefona MSG, ONAY gönder
     3. Aracıyım: hop_count sınıra ulaştıysa at; değilse hop_count++ yap ve yay
*/

// ---------- Kütüphaneler ----------
#include <stdio.h>
#include <string.h>
#include <stdbool.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/gpio.h"
#include "driver/spi_master.h"
#include "driver/i2c_master.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_random.h"
#include "esp_timer.h"
#include "esp_attr.h"
#include "sdkconfig.h"
#include "ssd1306.h"
#include "freertos/queue.h"

// BLE (NimBLE) ve kalıcı bellek
#include "nvs_flash.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "host/ble_hs.h"
#include "host/util/util.h"
#include "services/gap/ble_svc_gap.h"
#include "services/gatt/ble_svc_gatt.h"

static const char *TAG = "mesh";

// =====================================================================
// AYARLAR
// Her kart açılışta ekranın 3. satırında MAC'inin tamamını gösterir
// (ör. F0:24:F9:B1:5A:00). Oradan okuyup 6 baytı sırayla yaz.
// =====================================================================

#define ID_LEN  6                        // kimlik = MAC'in tamamı = 6 bayt

// Kartlarımız: F0:24:F9:B1:5A:00 (5A00)   F0:24:F9:91:82:C0 (82C0)   F0:24:F9:91:82:90 (8290)

// ---- HAZIR MESAJ (sonradan değiştirilecek) ----
// Telefon sadece "SEND" yollarsa ya da hedef/metin yazmazsa bu değerler kullanılır.
// Hedefi boş bırakmak istersen 6 baytı da 0x00 yap: o zaman telefon hedef yazmak zorunda.
static const uint8_t PRESET_DEST[ID_LEN] = { 0xF0, 0x24, 0xF9, 0x91, 0x82, 0xC0 };   // ESP-82C0
#define PRESET_TEXT    "Telefonum kapandi"

// 1: telefon SEND ile hedef/metin gönderdiyse onları kullan (yoksa hazırlar)
// 0: telefon ne gönderirse göndersin HER ZAMAN hazır hedef ve hazır metin gider
#define USE_PHONE_TARGET  1

// Masa testi kuralı: bir kart, KENDİSİNE gelen paketi (mesaj ya da onay) doğrudan
// kaynağından duyduysa (hop_count == 0) yok sayar. Böylece kartlar yan yanayken bile
// paket ancak bir aracı üzerinden ulaşır. Kurala rol değil, paketin kendisi karar verir.
// Sahada (kartlar uzaktayken) 0 yap.
#define TEST_IGNORE_DIRECT  1

#define ACK_TIMEOUT_MS      15000  // gönderen bu süre içinde onay alamazsa ekrana yazar

// ---------- Pinler ve SX1278 yazmaçları ----------

// T3 V1.6.1: ESP32 ile SX1278 arasındaki pinler
#define LORA_PIN_SCK   5
#define LORA_PIN_MISO  19
#define LORA_PIN_MOSI  27
#define LORA_PIN_CS    18
#define LORA_PIN_RST   23

// SX1278 yazmaç adresleri (isimler veri sayfasındakiyle aynı)
#define REG_FIFO                 0x00
#define REG_OP_MODE              0x01
#define REG_FRF_MSB              0x06
#define REG_FRF_MID              0x07
#define REG_FRF_LSB              0x08
#define REG_PA_CONFIG            0x09
#define REG_FIFO_ADDR_PTR        0x0D
#define REG_FIFO_TX_BASE_ADDR    0x0E
#define REG_FIFO_RX_BASE_ADDR    0x0F
#define REG_FIFO_RX_CURRENT_ADDR 0x10   // son gelen paketin FIFO'daki başlangıcı
#define REG_IRQ_FLAGS            0x12
#define REG_RX_NB_BYTES          0x13   // son gelen paketin uzunluğu
#define REG_PKT_SNR_VALUE        0x19   // son paketin SNR değeri
#define REG_PKT_RSSI_VALUE       0x1A   // son paketin sinyal gücü
#define REG_MODEM_CONFIG_1       0x1D
#define REG_MODEM_CONFIG_2       0x1E
#define REG_PAYLOAD_LENGTH       0x22
#define REG_MODEM_CONFIG_3       0x26
#define REG_RSSI_WIDEBAND        0x2C   // geniş bant gürültü ölçümü: rastgele sayı üretmek için
#define REG_VERSION              0x42

// RegOpMode değerleri: en üst bit 1 = LoRa modu
#define MODE_SLEEP          0x80
#define MODE_STANDBY        0x81
#define MODE_TX             0x83
#define MODE_RX_CONTINUOUS  0x85        // sürekli dinle

// RegIrqFlags bitleri
#define IRQ_TX_DONE            0x08     // gönderim bitti
#define IRQ_PAYLOAD_CRC_ERROR  0x20     // paket bozuk geldi
#define IRQ_RX_DONE            0x40     // paket geldi

#define SX1278_VERSION   0x12           // RegVersion'ın beklenen değeri
#define RSSI_OFFSET_LF   (-164)         // 433 MHz (düşük frekans portu) için veri sayfasındaki sabit

static spi_device_handle_t s_lora_spi;

// ---------- Mesh paket yapısı ----------

#define MSG_TYPE_MESSAGE  1
#define MSG_TYPE_ACK      2
#define MAX_HOPS          5          // bir paket en fazla 5 kez aktarılabilir

// Bayt numaraları 0'dan sayılır. Rota alanı YOK: kim neyi gördü bilgisi kartların içinde.
typedef struct __attribute__((packed)) {
    uint8_t  type;                   // bayt 0      : 1 = mesaj, 2 = onay
    uint16_t msg_id;                 // bayt 1–2    : gönderenin mesaj numarası (onayda aynı kalır)
    uint8_t  source_id[ID_LEN];      // bayt 3–8    : paketi oluşturan kartın MAC'i (6 bayt)
    uint8_t  dest_id[ID_LEN];        // bayt 9–14   : hedef kartın MAC'i (6 bayt)
    uint8_t  hop_count;              // bayt 15     : paket kaç kez aktarıldı (gönderende 0)
    uint8_t  relay_id[ID_LEN];       // bayt 16–21  : paketi en son aktaran kart (doğrudansa hepsi 0)
    char     text[48];               // bayt 22–69  : mesaj içeriği
} mesh_packet_t;                     // 1+2+6+6+1+6+48 = 70 bayt

// ---------- Bu kartın durumu ----------

static uint8_t  s_my_id[ID_LEN];     // MAC'in tamamı (ör. 24:0A:C4:12:82:C0)
static char     s_my_name[16];       // ekranda gösterilen kısa ad (ör. "ESP-82C0")
static uint16_t s_next_msg_id;       // bir sonraki mesajın numarası (açılışta rastgele başlar)

// Gönderen kart için: onay bekleniyor mu?
static bool     s_waiting_ack = false;
static uint16_t s_waiting_msg_id = 0;
static int64_t  s_ack_deadline_us = 0;

// =====================================================================
// KİMLİK: 6 baytlık MAC adresleriyle çalışan küçük yardımcılar
// =====================================================================

// İki kimlik aynı mı? memcmp 6 baytı karşılaştırır, hepsi aynıysa 0 döner.
static bool id_equal(const uint8_t *a, const uint8_t *b)
{
    return memcmp(a, b, ID_LEN) == 0;
}

// Kimliği bir yerden diğerine kopyalar (6 bayt).
static void id_copy(uint8_t *dst, const uint8_t *src)
{
    memcpy(dst, src, ID_LEN);
}

// Kimliğin 6 baytı da 0 mı? (relay_id boşsa paket doğrudan gelmiştir)
static bool id_is_zero(const uint8_t *a)
{
    for (int i = 0; i < ID_LEN; i++) {
        if (a[i] != 0) {
            return false;
        }
    }
    return true;
}

// Ekran ve log için kısa ad: son 2 bayt, ör. "82C0".
// Sadece GÖSTERMEK için; karşılaştırmalarda her zaman 6 bayt kullanılır.
static void id_short(const uint8_t *id, char *out, int out_size)
{
    snprintf(out, out_size, "%02X%02X", id[4], id[5]);
}

// MAC'in tamamını "24:0A:C4:12:82:C0" biçiminde yazar (17 karakter, ekrana sığar).
static void id_full(const uint8_t *id, char *out, int out_size)
{
    snprintf(out, out_size, "%02X:%02X:%02X:%02X:%02X:%02X",
             id[0], id[1], id[2], id[3], id[4], id[5]);
}

// =====================================================================
// EKRAN
// =====================================================================

static ssd1306_handle_t ekran;

static void ekran_baslat(void)
{
    i2c_master_bus_config_t bus_ayar = {
        .i2c_port = I2C_NUM_0,
        .sda_io_num = 21,             // T3'te ekranın SDA pini
        .scl_io_num = 22,             // T3'te ekranın SCL pini
        .clk_source = I2C_CLK_SRC_DEFAULT,
        .glitch_ignore_cnt = 7,
        .flags.enable_internal_pullup = true,
    };
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_ayar, &bus);

    ssd1306_config_t ekran_ayar = {
        .bus = SSD1306_I2C,
        .width = 128,
        .height = 64,
        .iface.i2c = {
            .port = I2C_NUM_0,
            .addr = 0x3C,             // ekranın I2C adresi
            .rst_gpio = -1,           // T3'te ekranın ayrı reset pini yok
        },
    };
    ssd1306_new_i2c(&ekran_ayar, &ekran);
}

// Ekran düzeni: en üstte kartın kısa adı, altında 4 satır bilgi.
// Boş bırakılacak satır için "" ver.
static void display_show(const char *line1, const char *line2,
                         const char *line3, const char *line4)
{
    ssd1306_clear(ekran);
    ssd1306_draw_text(ekran, 0, 0,  s_my_name, true);
    ssd1306_draw_text(ekran, 0, 16, line1, true);
    ssd1306_draw_text(ekran, 0, 28, line2, true);
    ssd1306_draw_text(ekran, 0, 40, line3, true);
    ssd1306_draw_text(ekran, 0, 52, line4, true);   // 52 + 8 = 60: ekrana sığar
    ssd1306_display(ekran);
}

// Uzun bir metnin 'start'. karakterinden itibaren en fazla 21 karakterini 'out'a kopyalar
// (ekranın bir satırına 21 karakter sığıyor)
static void text_slice(const char *text, int start, char *out, int out_size)
{
    int len = strlen(text);
    if (start >= len) {
        out[0] = '\0';
        return;
    }
    snprintf(out, out_size, "%.21s", text + start);
}

// =====================================================================
// RADYO: SPI ile yazmaç erişimi  (değişmedi)
// =====================================================================

static void lora_write_reg(uint8_t reg, uint8_t value)
{
    spi_transaction_t t = {
        .flags = SPI_TRANS_USE_TXDATA,
        .length = 16,                          // 2 bayt = 16 bit
        .tx_data = { reg | 0x80, value },      // en üst bit 1: yaz
    };
    spi_device_polling_transmit(s_lora_spi, &t);
}

static uint8_t lora_read_reg(uint8_t reg)
{
    spi_transaction_t t = {
        .flags = SPI_TRANS_USE_TXDATA | SPI_TRANS_USE_RXDATA,
        .length = 16,
        .tx_data = { reg & 0x7F, 0x00 },       // en üst bit 0: oku
    };
    spi_device_polling_transmit(s_lora_spi, &t);
    return t.rx_data[1];                       // cevap 2. baytta gelir
}

static void lora_write_fifo(const uint8_t *data, int length)
{
    static WORD_ALIGNED_ATTR uint8_t buffer[256];   // DMA için kalıcı ve hizalı
    buffer[0] = REG_FIFO | 0x80;
    memcpy(&buffer[1], data, length);

    spi_transaction_t t = {
        .length = (length + 1) * 8,
        .tx_buffer = buffer,
    };
    spi_device_polling_transmit(s_lora_spi, &t);
}

// =====================================================================
// RADYO: başlatma, gönderme, dinleme  (değişmedi)
// =====================================================================

static void lora_init(void)
{
    // 1. SPI veriyolu
    spi_bus_config_t bus_config = {
        .mosi_io_num = LORA_PIN_MOSI,
        .miso_io_num = LORA_PIN_MISO,
        .sclk_io_num = LORA_PIN_SCK,
        .quadwp_io_num = -1,
        .quadhd_io_num = -1,
    };
    ESP_ERROR_CHECK(spi_bus_initialize(SPI2_HOST, &bus_config, SPI_DMA_CH_AUTO));

    // 2. SX1278'i veriyoluna ekle
    spi_device_interface_config_t device_config = {
        .clock_speed_hz = 1000000,    // 1 MHz
        .mode = 0,
        .spics_io_num = LORA_PIN_CS,
        .queue_size = 1,
    };
    ESP_ERROR_CHECK(spi_bus_add_device(SPI2_HOST, &device_config, &s_lora_spi));

    // 3. Çipi sıfırla
    gpio_reset_pin(LORA_PIN_RST);
    gpio_set_direction(LORA_PIN_RST, GPIO_MODE_OUTPUT);
    gpio_set_level(LORA_PIN_RST, 0);
    vTaskDelay(pdMS_TO_TICKS(10));
    gpio_set_level(LORA_PIN_RST, 1);
    vTaskDelay(pdMS_TO_TICKS(10));

    // 4. İletişim testi
    uint8_t chip_version = lora_read_reg(REG_VERSION);
    ESP_LOGI(TAG, "SX1278 version: 0x%02X", chip_version);
    if (chip_version != SX1278_VERSION) {
        ESP_LOGE(TAG, "Radio chip not responding! Check pins.");
        display_show("RADYO HATASI", "SX1278 cevap", "vermiyor", "");
        while (1) { vTaskDelay(pdMS_TO_TICKS(1000)); }
    }

    // 5. Radyo ayarları (üç kartta aynı olmalı)
    lora_write_reg(REG_OP_MODE, MODE_SLEEP);        // LoRa modu sadece uykuda açılır
    vTaskDelay(pdMS_TO_TICKS(10));

    lora_write_reg(REG_FRF_MSB, 0x6C);              // 433,5 MHz = 0x6C6000
    lora_write_reg(REG_FRF_MID, 0x60);
    lora_write_reg(REG_FRF_LSB, 0x00);

    lora_write_reg(REG_PA_CONFIG, 0x88);            // PA_BOOST, ~10 dBm
    lora_write_reg(REG_MODEM_CONFIG_1, 0x72);       // BW 125 kHz, CR 4/5, açık başlık
    lora_write_reg(REG_MODEM_CONFIG_2, 0x94);       // SF9, CRC açık
    lora_write_reg(REG_MODEM_CONFIG_3, 0x04);       // otomatik kazanç

    lora_write_reg(REG_FIFO_TX_BASE_ADDR, 0x00);
    lora_write_reg(REG_FIFO_RX_BASE_ADDR, 0x00);

    lora_write_reg(REG_OP_MODE, MODE_STANDBY);
    ESP_LOGI(TAG, "Radio ready: 433.5 MHz, SF9, BW125");
}

static void lora_send(const uint8_t *data, int length)
{
    lora_write_reg(REG_OP_MODE, MODE_STANDBY);      // dinlemeyi bırak
    lora_write_reg(REG_FIFO_ADDR_PTR, 0x00);        // FIFO başına git
    lora_write_fifo(data, length);                  // veriyi FIFO'ya yaz
    lora_write_reg(REG_PAYLOAD_LENGTH, length);     // gönderilecek uzunluğu yaz
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // eski bayrakları temizle
    lora_write_reg(REG_OP_MODE, MODE_TX);           // gönderime başla

    while ((lora_read_reg(REG_IRQ_FLAGS) & IRQ_TX_DONE) == 0) {   // gönderim bitene kadar bekle
        vTaskDelay(pdMS_TO_TICKS(10));
    }
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // bayrakları temizle
}

static void lora_start_receive(void)
{
    lora_write_reg(REG_FIFO_ADDR_PTR, 0x00);        // FIFO başına git
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // eski bayrakları temizle
    lora_write_reg(REG_OP_MODE, MODE_RX_CONTINUOUS); // sürekli dinlemeye başla
}

// Radyodan 16 bitlik GERÇEK rastgele sayı üretir.
// Neden gerekli? Wi-Fi/Bluetooth kapalıyken esp_random() her açılışta aynı diziyi
// üretebiliyor. O zaman reset sonrası mesaj numarası da aynı çıkar ve diğer kartlar
// yeni mesajı "daha once goruldu" diye atar.
// SX1278 veri sayfası bu iş için RegRssiWideband'ın en alt bitini öneriyor:
// anten sürekli havadaki gürültüyü ölçtüğü için bu bit her okumada rastgele değişir.
// Çağırmadan önce radyo dinleme modunda olmalı (lora_start_receive).
static uint16_t lora_random16(void)
{
    uint16_t value = 0;
    for (int i = 0; i < 16; i++) {
        vTaskDelay(pdMS_TO_TICKS(1));                         // yeni ölçüm için kısa bekle
        value = (value << 1) | (lora_read_reg(REG_RSSI_WIDEBAND) & 0x01);  // en alt biti ekle
    }
    return value;
}

// Paket geldiyse okur.
// Dönüş: paket uzunluğu, paket yoksa 0, bozuk paket geldiyse -1
static int lora_receive(uint8_t *data, int max_length, int *rssi, float *snr)
{
    uint8_t flags = lora_read_reg(REG_IRQ_FLAGS);
    if ((flags & IRQ_RX_DONE) == 0) {
        return 0;                                   // henüz paket yok
    }
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // bayrakları temizle

    if (flags & IRQ_PAYLOAD_CRC_ERROR) {
        return -1;                                  // paket havada bozulmuş
    }

    int length = lora_read_reg(REG_RX_NB_BYTES);    // kaç bayt geldi?
    if (length > max_length) {
        length = max_length;                        // tampondan taşma olmasın
    }

    // FIFO'da paketin başladığı yere git, baytları tek tek oku
    lora_write_reg(REG_FIFO_ADDR_PTR, lora_read_reg(REG_FIFO_RX_CURRENT_ADDR));
    for (int i = 0; i < length; i++) {
        data[i] = lora_read_reg(REG_FIFO);          // her okumada FIFO işaretçisi 1 ilerler
    }

    *rssi = RSSI_OFFSET_LF + lora_read_reg(REG_PKT_RSSI_VALUE);
    *snr = (int8_t)lora_read_reg(REG_PKT_SNR_VALUE) / 4.0f;
    return length;
}

// =====================================================================
// MESH: kart içindeki "gördüklerim" kuyruğu
// =====================================================================
//
// Rota artık pakette değil. Bir kart, gördüğü her paketi kendi içindeki
// dairesel kuyruğa yazar: (kaynak MAC, mesaj no, tip). Aynı paket tekrar
// gelirse kuyrukta bulur ve atar. Kuyruk dolunca en eski kaydın üstüne yazılır.
//
// Kuyruk ne kadar büyük olmalı?
//   - Kart aynı anda tek paket duyabilir ve her paket havada ~0,4 sn kalır.
//     Yani kuyruğa en hızlı ihtimalle ~0,4 sn'de bir yeni kayıt girer.
//   - 32 kayıt en erken ~13 sn'de dolar (32 × 0,4).
//   - Bir paketin ağdaki ömrü: MAX_HOPS × atlama süresi ≈ 5 × 0,7 sn ≈ 3,5 sn.
//   - Kural: kuyruğun dolma süresi > paketin ömrü. 13 sn > 3,5 sn, güvenli.
//     Paket kuyruktan silinmeden çok önce ağdan çıkmış olur.
//   - Bellek: 32 kayıt × 10 bayt = 320 bayt (9 bayt veri + derleyicinin hizalama için
//     eklediği 1 boş bayt). ESP32'nin 520 KB RAM'i yanında önemsiz.
// MAX_HOPS'u büyütürsen SEEN_SIZE'ı da aynı oranda büyüt.

typedef struct {
    uint8_t  source_id[ID_LEN];      // paketi oluşturan kart (6 bayt)
    uint16_t msg_id;                 // mesaj numarası
    uint8_t  type;                   // tip: onay mesajla aynı numarayı taşıdığı için şart
} seen_entry_t;

#define SEEN_SIZE 32
static seen_entry_t s_seen[SEEN_SIZE];
static int s_seen_next = 0;          // bir sonraki kaydın yazılacağı yer
static int s_seen_count = 0;         // kuyrukta kaç kayıt var

// Daha önce gördüysem true döner. Görmediysem kuyruğa ekler ve false döner.
static bool seen_before(const mesh_packet_t *p)
{
    for (int i = 0; i < s_seen_count; i++) {
        if (id_equal(s_seen[i].source_id, p->source_id) &&   // aynı kart mı (6 bayt)
            s_seen[i].msg_id == p->msg_id &&                 // aynı mesaj numarası mı
            s_seen[i].type   == p->type) {                   // aynı tip mi
            return true;
        }
    }
    // Görmemişim: en eski yerin üstüne yaz
    id_copy(s_seen[s_seen_next].source_id, p->source_id);
    s_seen[s_seen_next].msg_id = p->msg_id;
    s_seen[s_seen_next].type   = p->type;
    s_seen_next = (s_seen_next + 1) % SEEN_SIZE;              // 31'den sonra 0'a dön
    if (s_seen_count < SEEN_SIZE) {
        s_seen_count++;
    }
    return false;
}

static const char *type_name(uint8_t type)
{
    return (type == MSG_TYPE_ACK) ? "ONAY" : "MESAJ";
}

// Ekranın son satırı için: "dogrudan geldi" ya da "2 atl. son:82C0"
static void hop_info(const mesh_packet_t *p, char *out, int out_size)
{
    if (p->hop_count == 0 || id_is_zero(p->relay_id)) {
        snprintf(out, out_size, "dogrudan geldi");
    } else {
        char relay[8];
        id_short(p->relay_id, relay, sizeof(relay));
        snprintf(out, out_size, "%d atl. son:%s", p->hop_count, relay);
    }
}

// Paketi gönderir: önce kendi kuyruğuma ekle (geri dönerse tanıyayım), sonra yay, sonra dinlemeye dön
static void mesh_send(mesh_packet_t *p)
{
    seen_before(p);                                 // sonucu önemli değil, amaç kuyruğa eklemek

    char src[8], dst[8];
    id_short(p->source_id, src, sizeof(src));
    id_short(p->dest_id, dst, sizeof(dst));

    int64_t start_us = esp_timer_get_time();
    lora_send((uint8_t *)p, sizeof(*p));
    int64_t airtime_ms = (esp_timer_get_time() - start_us) / 1000;
    lora_start_receive();

    ESP_LOGI(TAG, "TX %s #%04X %s->%s hop=%d (%d bayt, %lld ms)",
             type_name(p->type), p->msg_id, src, dst, p->hop_count, (int)sizeof(*p), airtime_ms);
}

// =====================================================================
// BLE: telefonla bağlantı (Nordic UART Service)
// =====================================================================
//
// Kart, adı "ESP-XXXX" olan bir BLE cihazı gibi yayın yapar. Reklamın içine
// 6 baytlık kimliğini (MAC) "üretici verisi" olarak koyar: telefon, kartın tam
// kimliğini bağlanmadan önce bilir. (BLE adresi WiFi MAC'inden farklıdır, +2.)
//
// NimBLE kendi görevinde (task) çalışır. Oradan gelen komutları doğrudan işlemiyoruz:
// bir kuyruğa koyuyoruz, ana döngü sırası gelince işliyor. Böylece LoRa ve ekran
// her zaman tek bir görevden kullanılıyor, çakışma olmuyor.

// NUS UUID'leri (veri sayfası gösteriminin bayt bayt TERSİ yazılır)
// 6E400001-B5A3-F393-E0A9-E50E24DCCA9E : servis
static const ble_uuid128_t NUS_SVC_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x01, 0x00, 0x40, 0x6E);
// 6E400002-... : RX (telefon yazar)
static const ble_uuid128_t NUS_RX_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x02, 0x00, 0x40, 0x6E);
// 6E400003-... : TX (kart bildirim gönderir)
static const ble_uuid128_t NUS_TX_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x03, 0x00, 0x40, 0x6E);

static uint16_t s_tx_handle;                               // TX karakteristiğinin numarası (NimBLE doldurur)
static uint16_t s_conn_handle = BLE_HS_CONN_HANDLE_NONE;   // bağlı telefon (yoksa NONE)
static bool     s_notify_on = false;                       // telefon bildirimleri açtı mı?
static uint8_t  s_own_addr_type;
static volatile int s_ble_event = 0;                       // ana döngüye haber: 1 bağlandı, 2 koptu

// Telefondan gelen yazma parçaları bu kuyruğa girer
typedef struct {
    uint16_t len;
    char     data[128];
} ble_chunk_t;
static QueueHandle_t s_ble_queue;

static void ble_advertise(void);

// Telefona bir satır gönderir (bağlı değilse ya da bildirim kapalıysa sessizce geçer)
static void ble_send_line(const char *line)
{
    if (s_conn_handle == BLE_HS_CONN_HANDLE_NONE || !s_notify_on) {
        return;
    }
    struct os_mbuf *om = ble_hs_mbuf_from_flat(line, strlen(line));
    if (om != NULL) {
        ble_gatts_notify_custom(s_conn_handle, s_tx_handle, om);
    }
    ESP_LOGI(TAG, "BLE> %s", line);
}

// Telefon RX karakteristiğine yazınca NimBLE bu fonksiyonu çağırır
static int nus_access(uint16_t conn_handle, uint16_t attr_handle,
                      struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR) {
        return BLE_ATT_ERR_UNLIKELY;                       // TX okunmaz, sadece bildirim
    }
    ble_chunk_t chunk = {0};
    uint16_t len = 0;
    if (ble_hs_mbuf_to_flat(ctxt->om, chunk.data, sizeof(chunk.data) - 1, &len) != 0) {
        return BLE_ATT_ERR_UNLIKELY;
    }
    chunk.len = len;
    xQueueSend(s_ble_queue, &chunk, 0);                    // ana döngü işleyecek
    return 0;
}

// GATT tablosu: 1 servis, 2 karakteristik
static const struct ble_gatt_svc_def s_gatt_svcs[] = {
    {
        .type = BLE_GATT_SVC_TYPE_PRIMARY,
        .uuid = &NUS_SVC_UUID.u,
        .characteristics = (struct ble_gatt_chr_def[]) {
            {   // RX: telefon -> kart
                .uuid = &NUS_RX_UUID.u,
                .access_cb = nus_access,
                .flags = BLE_GATT_CHR_F_WRITE | BLE_GATT_CHR_F_WRITE_NO_RSP,
            },
            {   // TX: kart -> telefon
                .uuid = &NUS_TX_UUID.u,
                .access_cb = nus_access,
                .flags = BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &s_tx_handle,
            },
            { 0 },                                         // liste sonu
        },
    },
    { 0 },                                                 // liste sonu
};

// Bağlantı olayları
static int gap_event(struct ble_gap_event *event, void *arg)
{
    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status == 0) {
            s_conn_handle = event->connect.conn_handle;
            s_ble_event = 1;
            ESP_LOGI(TAG, "BLE: telefon baglandi");
        } else {
            ble_advertise();                               // bağlantı olmadı, yayına devam
        }
        break;
    case BLE_GAP_EVENT_DISCONNECT:
        s_conn_handle = BLE_HS_CONN_HANDLE_NONE;
        s_notify_on = false;
        s_ble_event = 2;
        ESP_LOGI(TAG, "BLE: telefon koptu");
        ble_advertise();                                   // yeni bağlantı için tekrar yayın
        break;
    case BLE_GAP_EVENT_SUBSCRIBE:
        if (event->subscribe.attr_handle == s_tx_handle) {
            s_notify_on = event->subscribe.cur_notify;     // telefon bildirimleri açtı/kapattı
        }
        break;
    case BLE_GAP_EVENT_ADV_COMPLETE:
        ble_advertise();
        break;
    case BLE_GAP_EVENT_MTU:
        ESP_LOGI(TAG, "BLE: MTU=%d", event->mtu.value);
        break;
    default:
        break;
    }
    return 0;
}

// Reklam: ad "ESP-XXXX" + üretici verisi (0xFFFF + 6 bayt kimlik)
static void ble_advertise(void)
{
    static uint8_t mfg[2 + ID_LEN];
    mfg[0] = 0xFF;                                         // şirket kimliği 0xFFFF (test amaçlı)
    mfg[1] = 0xFF;
    memcpy(&mfg[2], s_my_id, ID_LEN);                      // kartın 6 baytlık kimliği

    struct ble_hs_adv_fields fields = {0};
    fields.flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP;
    fields.name = (uint8_t *)s_my_name;
    fields.name_len = strlen(s_my_name);
    fields.name_is_complete = 1;
    fields.mfg_data = mfg;
    fields.mfg_data_len = sizeof(mfg);
    ble_gap_adv_set_fields(&fields);                       // 3 + 10 + 10 = 23 bayt (sınır 31)

    struct ble_gap_adv_params params = {0};
    params.conn_mode = BLE_GAP_CONN_MODE_UND;              // herkes bağlanabilir
    params.disc_mode = BLE_GAP_DISC_MODE_GEN;              // taramada görünür
    ble_gap_adv_start(s_own_addr_type, NULL, BLE_HS_FOREVER, &params, gap_event, NULL);
}

static void ble_on_sync(void)                              // BLE yığını hazır olunca
{
    ble_hs_util_ensure_addr(0);
    ble_hs_id_infer_auto(0, &s_own_addr_type);
    ble_advertise();
    ESP_LOGI(TAG, "BLE: yayin basladi (%s)", s_my_name);
}

static void ble_host_task(void *param)
{
    nimble_port_run();                                     // BLE burada sonsuza kadar döner
    nimble_port_freertos_deinit();
}

static void ble_start(void)
{
    esp_err_t err = nvs_flash_init();                      // BLE ayarları için kalıcı bellek
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        nvs_flash_erase();
        nvs_flash_init();
    }
    s_ble_queue = xQueueCreate(8, sizeof(ble_chunk_t));

    ESP_ERROR_CHECK(nimble_port_init());
    ble_hs_cfg.sync_cb = ble_on_sync;
    ble_svc_gap_init();
    ble_svc_gatt_init();
    ble_gatts_count_cfg(s_gatt_svcs);
    ble_gatts_add_svcs(s_gatt_svcs);
    ble_svc_gap_device_name_set(s_my_name);
    nimble_port_freertos_init(ble_host_task);
}

// 12 haneli hex metni 6 bayta çevirir ("F024F99182C0" -> F0 24 F9 91 82 C0). Hatalıysa false.
static bool hex12_to_id(const char *hex, uint8_t *out)
{
    if (strlen(hex) < 12) {
        return false;
    }
    for (int i = 0; i < ID_LEN; i++) {
        unsigned int b;
        if (sscanf(hex + i * 2, "%2x", &b) != 1) {
            return false;
        }
        out[i] = (uint8_t)b;
    }
    return true;
}

// Kimliği telefona yollamak için 12 haneli hex yazar ("F024F99182C0")
static void id_hex12(const uint8_t *id, char *out, int out_size)
{
    snprintf(out, out_size, "%02X%02X%02X%02X%02X%02X", id[0], id[1], id[2], id[3], id[4], id[5]);
}

// =====================================================================
// MESH: paket geldiğinde verilen karar
// =====================================================================

static void handle_packet(mesh_packet_t *p, int rssi)
{
    char src[8], dst[8], info[32];
    id_short(p->source_id, src, sizeof(src));
    id_short(p->dest_id, dst, sizeof(dst));
    hop_info(p, info, sizeof(info));

    ESP_LOGI(TAG, "RX %s #%04X %s->%s hop=%d (%s) rssi=%d",
             type_name(p->type), p->msg_id, src, dst, p->hop_count, info, rssi);

#if TEST_IGNORE_DIRECT
    // Masa testi: paket BANA geliyor ama hiç aktarılmamış (hop_count == 0), yani
    // kaynağından doğrudan duydum. Mesaj da olsa onay da olsa yok say.
    // Kuyruğa eklemeden çıkıyoruz ki aracıdan gelen kopya kabul edilsin.
    if (id_equal(p->dest_id, s_my_id) && p->hop_count == 0) {
        ESP_LOGW(TAG, "  -> test kurali: dogrudan gelen %s yok sayildi", type_name(p->type));
        return;
    }
#endif

    // ---- 1. Kopya kontrolü: kart içindeki kuyruğa bak ----
    if (seen_before(p)) {
        ESP_LOGI(TAG, "  -> daha once goruldu, atildi: #%04X %s->%s", p->msg_id, src, dst);
        return;
    }

    char line1[40], line2[40], line3[40], line4[40];

    // ---- 2. Hedef ben miyim? (6 baytın hepsi karşılaştırılır) ----
    if (id_equal(p->dest_id, s_my_id)) {

        if (p->type == MSG_TYPE_ACK) {
            // Gönderdiğim mesajın onayı geldi
            ESP_LOGI(TAG, "  -> ONAY bana geldi: mesaj #%04X ulasti", p->msg_id);
            if (s_waiting_ack && p->msg_id == s_waiting_msg_id) {
                s_waiting_ack = false;
            }
            char from12[16], ble_line[64];
            id_hex12(p->source_id, from12, sizeof(from12));
            snprintf(ble_line, sizeof(ble_line), "ACK %04X %s %d\n", p->msg_id, from12, p->hop_count);
            ble_send_line(ble_line);                       // telefona: mesaj ulaştı
            snprintf(line1, sizeof(line1), "MESAJ GITTI");
            snprintf(line2, sizeof(line2), "#%04X onay:%s", p->msg_id, src);
            snprintf(line3, sizeof(line3), "onay yolu:");
            snprintf(line4, sizeof(line4), "%s", info);   // ör. "1 atl. son:91F0"
            display_show(line1, line2, line3, line4);
            return;
        }

        // MESAJ bana geldi: göster
        ESP_LOGI(TAG, "  -> MESAJ bana geldi: \"%s\"", p->text);
        snprintf(line1, sizeof(line1), "Kimden: ESP-%s", src);
        text_slice(p->text, 0,  line2, sizeof(line2));
        text_slice(p->text, 21, line3, sizeof(line3));
        snprintf(line4, sizeof(line4), "%s", info);       // aracıdan geçtiğinin kanıtı
        display_show(line1, line2, line3, line4);

        // Bu karta bağlı bir telefon varsa mesajı ona da ilet
        char src12[16], relay12[16], ble_line[128];
        id_hex12(p->source_id, src12, sizeof(src12));
        if (p->hop_count == 0 || id_is_zero(p->relay_id)) {
            snprintf(relay12, sizeof(relay12), "-");
        } else {
            id_hex12(p->relay_id, relay12, sizeof(relay12));
        }
        snprintf(ble_line, sizeof(ble_line), "MSG %s %d %s %s\n", src12, p->hop_count, relay12, p->text);
        ble_send_line(ble_line);

        // ONAY hazırla: aynı paket, yönü ters, sayaçlar sıfırdan
        mesh_packet_t ack = *p;
        ack.type = MSG_TYPE_ACK;
        id_copy(ack.dest_id, p->source_id);         // hedef: mesajı gönderen
        id_copy(ack.source_id, s_my_id);            // kaynak: ben
        ack.hop_count = 0;                          // henüz hiç aktarılmadı
        memset(ack.relay_id, 0, ID_LEN);            // aktaran yok

        vTaskDelay(pdMS_TO_TICKS(100 + esp_random() % 400));   // aracı aktarırken çarpışmasın
        mesh_send(&ack);
        return;
    }

    // ---- 3. Aracıyım: atlama hakkı kaldı mı? ----
    // Geri yankıyı artık rota değil, yukarıdaki kuyruk önlüyor:
    // bu paketi aktardığımda kuyruğa yazıldı, geri gelirse 1. adımda atılır.
    if (p->hop_count >= MAX_HOPS) {
        ESP_LOGW(TAG, "  -> atlama siniri doldu (%d), paket olur", p->hop_count);
        return;
    }

    snprintf(line1, sizeof(line1), "Paket var, alici");
    snprintf(line2, sizeof(line2), "ben degilim (%s)", type_name(p->type));
    snprintf(line3, sizeof(line3), "%s>%s #%04X", src, dst, p->msg_id);
    snprintf(line4, sizeof(line4), "%ddBm aktariliyor", rssi);
    display_show(line1, line2, line3, line4);

    mesh_packet_t relay = *p;
    relay.hop_count++;                              // bir atlama daha
    id_copy(relay.relay_id, s_my_id);               // son aktaran: ben
    ESP_LOGI(TAG, "  -> aracilik: hop=%d", relay.hop_count);
    vTaskDelay(pdMS_TO_TICKS(100 + esp_random() % 400));       // birden fazla aracı varsa çarpışmasın
    mesh_send(&relay);
}

// =====================================================================
// ANA PROGRAM
// =====================================================================

void app_main(void)
{
    ekran_baslat();

    // Kimliğim: MAC adresinin tamamı (6 bayt)
    esp_read_mac(s_my_id, ESP_MAC_WIFI_STA);
    char short_id[8], full_id[24];
    id_short(s_my_id, short_id, sizeof(short_id));
    id_full(s_my_id, full_id, sizeof(full_id));
    snprintf(s_my_name, sizeof(s_my_name), "ESP-%s", short_id);   // ekranda kısa ad
    ESP_LOGW(TAG, "  -> MAC (kimlik): %s", full_id);

    // Herkes düğüm: dinler, aktarır; telefon bağlanırsa gönderen olur
    ESP_LOGI(TAG, "Ben %s (%s), paket=%d bayt", s_my_name, full_id, (int)sizeof(mesh_packet_t));
    display_show("DUGUM - dinliyor", "MAC:", full_id, "Telefon: yok");

    lora_init();
    lora_start_receive();

    // Mesaj numarası rastgele başlasın: kart reset'lenince eski numaralarla karışmasın.
    // Radyonun gürültüsünden gelen gerçek rastgele sayı kullanılıyor (lora_random16'ya bak).
    s_next_msg_id = lora_random16() ^ (esp_random() & 0xFFFF);
    ESP_LOGI(TAG, "Ilk mesaj numarasi: #%04X", s_next_msg_id);

    ble_start();                                    // BLE yayını başlasın, telefon bağlanabilsin

    uint8_t rx_buffer[255];
    char    cmd_line[160];                          // telefondan gelen satırı biriktirme tamponu
    int     cmd_len = 0;

    while (1) {
        // ---- 1. Paket geldi mi? ----
        int rssi = 0;
        float snr = 0;
        int length = lora_receive(rx_buffer, sizeof(rx_buffer), &rssi, &snr);

        if (length == sizeof(mesh_packet_t)) {      // tam 70 bayt: bizim paketimiz
            mesh_packet_t p;
            memcpy(&p, rx_buffer, sizeof(p));       // baytları struct'a çevir
            p.text[sizeof(p.text) - 1] = '\0';      // havadan gelen metin '\0' ile bitmeyebilir
            handle_packet(&p, rssi);
        } else if (length == -1) {
            ESP_LOGW(TAG, "RX CRC hatasi (bozuk paket)");
        } else if (length > 0) {
            ESP_LOGW(TAG, "RX beklenmeyen uzunluk: %d bayt", length);
        }

        // ---- 2. Telefon bağlandı / koptu mu? (ekranı sadece bu görev çizer) ----
        if (s_ble_event != 0) {
            display_show("DUGUM - dinliyor", "MAC:", full_id,
                         (s_ble_event == 1) ? "Telefon: BAGLI" : "Telefon: yok");
            s_ble_event = 0;
        }

        // ---- 3. Telefondan komut geldi mi? ----
        ble_chunk_t chunk;
        while (xQueueReceive(s_ble_queue, &chunk, 0) == pdTRUE) {
            for (int i = 0; i < chunk.len; i++) {
                char c = chunk.data[i];
                if (c == '\r') {
                    continue;
                }
                if (c != '\n' && cmd_len < (int)sizeof(cmd_line) - 1) {
                    cmd_line[cmd_len++] = c;        // satır bitene kadar biriktir
                    continue;
                }
                if (c != '\n') {
                    continue;                       // çok uzun satır: '\n' gelene kadar at
                }
                cmd_line[cmd_len] = '\0';
                cmd_len = 0;
                ESP_LOGI(TAG, "BLE< %s", cmd_line);

                if (strcmp(cmd_line, "HELLO") == 0) {
                    // ---- HELLO: kimliğimi bildir ----
                    char me12[16], reply[32];
                    id_hex12(s_my_id, me12, sizeof(me12));
                    snprintf(reply, sizeof(reply), "ID %s\n", me12);
                    ble_send_line(reply);

                } else if (strncmp(cmd_line, "SEND", 4) == 0) {
                    // ---- SEND: bu kart gönderen olur ----
                    uint8_t dest[ID_LEN];
                    const char *text = PRESET_TEXT;
                    id_copy(dest, PRESET_DEST);     // önce hazır değerler

#if USE_PHONE_TARGET
                    // "SEND F024F99182C0 metin": telefon yazdıysa onları kullan
                    const char *arg = cmd_line + 4;
                    while (*arg == ' ') arg++;
                    uint8_t phone_dest[ID_LEN];
                    if (hex12_to_id(arg, phone_dest)) {
                        id_copy(dest, phone_dest);
                        arg += 12;
                        while (*arg == ' ') arg++;
                        if (*arg != '\0') {
                            text = arg;             // metin de verilmiş
                        }
                    }
#endif
                    if (id_is_zero(dest)) {
                        ble_send_line("ERR hedef yok\n");
                    } else if (id_equal(dest, s_my_id)) {
                        ble_send_line("ERR hedef bu kart\n");
                    } else {
                        mesh_packet_t msg = {0};    // her şeyi sıfırla (relay_id de 0 olur)
                        msg.type   = MSG_TYPE_MESSAGE;
                        msg.msg_id = s_next_msg_id++;
                        id_copy(msg.source_id, s_my_id);
                        id_copy(msg.dest_id, dest);
                        msg.hop_count = 0;
                        snprintf(msg.text, sizeof(msg.text), "%s", text);   // 47 karakterde kesilir

                        mesh_send(&msg);

                        s_waiting_ack     = true;
                        s_waiting_msg_id  = msg.msg_id;
                        s_ack_deadline_us = esp_timer_get_time() + ACK_TIMEOUT_MS * 1000LL;

                        char dst12[16], reply[48], dst[8], l1[40], l2[40];
                        id_hex12(dest, dst12, sizeof(dst12));
                        snprintf(reply, sizeof(reply), "SENT %04X %s\n", msg.msg_id, dst12);
                        ble_send_line(reply);

                        id_short(dest, dst, sizeof(dst));
                        snprintf(l1, sizeof(l1), "Gonderildi #%04X", msg.msg_id);
                        snprintf(l2, sizeof(l2), "-> ESP-%s", dst);
                        display_show(l1, l2, "Onay bekleniyor...", "(telefondan)");
                    }
                } else {
                    ble_send_line("ERR bilinmeyen komut\n");
                }
            }
        }

        // ---- 4. Onay zamanında gelmedi mi? ----
        if (s_waiting_ack && esp_timer_get_time() >= s_ack_deadline_us) {
            s_waiting_ack = false;
            ESP_LOGW(TAG, "Mesaj #%04X icin onay gelmedi", s_waiting_msg_id);
            char reply[32];
            snprintf(reply, sizeof(reply), "TIMEOUT %04X\n", s_waiting_msg_id);
            ble_send_line(reply);
            char l2[40];
            snprintf(l2, sizeof(l2), "#%04X", s_waiting_msg_id);
            display_show("ONAY GELMEDI", l2, "Telefondan", "tekrar gonder");
        }

        vTaskDelay(pdMS_TO_TICKS(10));
    }
}