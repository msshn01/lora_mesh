/* LoRa Mesh – kart + kişi adresli mesajlaşma, mesaj saklama (08-mesh-inbox)

   Üç karta da AYNI kod yüklenir. Her kart bir "merkez": en fazla MAX_PHONES telefon
   aynı anda Bluetooth ile bağlanabilir.

   Adres = KART + KİŞİ:
     - Telefon uygulamada takma ad girer, uygulama 4 baytlık kullanıcı kimliği üretir (ör. 7A3F91C2)
       ve karta bağlanınca "HELLO 7A3F91C2 Ali" diye kendini tanıtır.
     - Gönderen, alıcının KART kimliğini (12 hex) ve KİŞİ kimliğini (8 hex) girer.
     - Mesaj LoRa ile yayılır; aracı kartlar eskisi gibi aktarır.
     - Hedef kart "bana mı?" diye kart kimliğine bakar, sonra kendine bağlı telefonlarda
       o kişiyi arar:
         bağlıysa   -> telefona iletir, gönderene ONAY (ACK) yollar      (✓✓)
         bağlı değilse -> mesajı SAKLAR, gönderene SAKLANDI yollar         (alıcı kartında bekliyor)
                          kişi bağlanınca iletir ve o zaman ONAY yollar
     - Alıcı aynı karttaysa mesaj radyoya çıkmadan doğrudan iletilir (yakındakiyle konuşma).
     - Gönderilecek paketler sıraya girer; kanal boşken sırayla yayılır (dinle-sonra-konuş).
     - Aynı kişi yeniden bağlanırsa (eski bağlantı henüz düşmemiş olsa bile) eski bağlantı
       kapatılır, yenisi kabul edilir: bir kişi = bir telefon.

   Telefon <-> kart komutları (Nordic UART Service, düz metin, her satır '\n' ile biter):
     Telefon -> kart:
       HELLO <KISI_8HEX> <takma ad>                 kendini tanıt (bağlanınca ilk iş, ad en fazla 12)
       SEND <KART_12HEX> <KISI_8HEX> <metin>        mesaj gönder (en fazla 47 karakter, ASCII)
     Kart -> telefon:
       ID <KART_12HEX> <KISI_8HEX>                  HELLO kabul edildi
       SENT <MSGID_4HEX> <KART_12HEX> <KISI_8HEX>   kart mesajı aldı, gönderim sırasına koydu   (✓)
       STORED <MSGID_4HEX> <KISI_8HEX> <ATLAMA>     alıcının kartına ulaştı, kişi bağlı değil, bekliyor
       ACK <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <ad>   alıcının telefonuna ulaştı                   (✓✓)
       TIMEOUT <MSGID_4HEX>                         süre içinde ne ACK ne STORED geldi
       MSG <MSGID_4HEX> <KIMDEN_8HEX> <KART_12HEX> <ATLAMA> <SON_AKTARAN_12HEX|-> <ad>|<metin>
                                                    sana mesaj geldi (ad ile metin '|' ile ayrılır)
       ERR <aciklama>

   Karar sırası (her kart, her LoRa paketi için):
     0. (Masa testi) Paket bana gelmiş ama doğrudan mı geldi? -> evet: yok say
     1. (kart, mesaj no, tür) kuyrukta var mı?  -> evet: at
     2. Hedef kart ben miyim?
          MESAJ          -> kişi bağlıysa ilet + ONAY, değilse sakla + SAKLANDI
          ONAY/SAKLANDI  -> gönderen kişi bağlıysa telefona yaz, değilse sakla
     3. Değilse aracıyım: hop_count sınıra ulaştıysa at; değilse hop_count++ yap ve sıraya koy
*/

// ---------- Kütüphaneler ----------
#include <stdio.h>
#include <stdlib.h>
#include <ctype.h>
#include <inttypes.h>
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
// =====================================================================

#define ID_LEN  6                        // kart kimliği = MAC'in tamamı = 6 bayt

// Aynı anda bu karta bağlanabilecek telefon sayısı.
// menuconfig'te "NimBLE Options -> Maximum number of concurrent connections" en az bu kadar olmalı.
#define MAX_PHONES  4

// Ayar unutulursa 4. telefon sessizce bağlanamıyordu: artık derleme hata verir.
#if CONFIG_BT_NIMBLE_MAX_CONNECTIONS < MAX_PHONES
#error "menuconfig: NimBLE 'Maximum number of concurrent connections' en az MAX_PHONES olmali"
#endif

// Masa testi kuralı: bu karta gelen paket KAYNAK KARTTAN DOĞRUDAN geldiyse yok say.
// Böylece kartlar yan yanayken bile mesaj ancak aracı kart üzerinden ulaşır.
// Sahada (kartlar uzaktayken) 0 yap.
#define TEST_IGNORE_DIRECT  1

#define ACK_TIMEOUT_MS   20000           // gönderen kart bu sürede ACK ya da STORED alamazsa TIMEOUT
#define INBOX_SIZE       16              // kartın saklayabildiği bekleyen mesaj/bildirim sayısı
#define TXQ_SIZE         8               // gönderim sırasındaki en fazla paket
#define NICK_MAX         12              // takma ad en fazla 12 karakter (pakete sığsın)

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
#define REG_MODEM_STAT           0x18   // alıcı şu an bir paket yakaladı mı (kanal dolu mu)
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

// RegModemStat bitleri: 0 = sinyal algılandı, 1 = sinyale kilitlendi, 3 = başlık alındı
#define MODEM_STAT_BUSY        0x0B

#define SX1278_VERSION   0x12           // RegVersion'ın beklenen değeri
#define RSSI_OFFSET_LF   (-164)         // 433 MHz (düşük frekans portu) için veri sayfasındaki sabit

static spi_device_handle_t s_lora_spi;

// ---------- Mesh paket yapısı ----------

#define MSG_TYPE_MESSAGE   1             // mesaj
#define MSG_TYPE_ACK       2             // alıcının telefonuna ulaştı
#define MSG_TYPE_STORED    3             // alıcının kartına ulaştı ama kişi bağlı değil, saklandı
#define MAX_HOPS           5             // bir paket en fazla 5 kez aktarılabilir

// Bayt numaraları 0'dan sayılır.
typedef struct __attribute__((packed)) {
    uint8_t  type;                   // bayt 0      : 1 mesaj, 2 onay, 3 saklandı
    uint16_t msg_id;                 // bayt 1–2    : gönderen kartın mesaj numarası (onayda aynı kalır)
    uint8_t  source_id[ID_LEN];      // bayt 3–8    : paketi oluşturan KART
    uint8_t  dest_id[ID_LEN];        // bayt 9–14   : paketin gittiği KART
    uint32_t src_user;               // bayt 15–18  : gönderen KİŞİ
    uint32_t dest_user;              // bayt 19–22  : alıcı KİŞİ
    uint8_t  hop_count;              // bayt 23     : paket kaç kez aktarıldı (gönderende 0)
    uint8_t  relay_id[ID_LEN];       // bayt 24–29  : paketi en son aktaran kart (doğrudansa hepsi 0)
    char     name[NICK_MAX + 1];     // bayt 30–42  : gönderen kişinin takma adı
    char     text[48];               // bayt 43–90  : mesaj (onayda boş)
} mesh_packet_t;                     // 1+2+6+6+4+4+1+6+13+48 = 91 bayt

// ---------- Bu kartın durumu ----------

static uint8_t  s_my_id[ID_LEN];     // kartın MAC'i
static char     s_my_name[16];       // ekranda kısa ad (ör. "ESP-82C0")
static char     s_full_id[24];       // ekranda tam MAC
static uint16_t s_next_msg_id;       // bir sonraki paketin numarası (açılışta rastgele başlar)

// ---- Bu karta bağlı telefonlar (kişiler) ----
typedef struct {
    bool     used;                   // bu yer dolu mu
    uint16_t conn;                   // BLE bağlantı numarası
    bool     notify;                 // telefon bildirimleri açtı mı (açmadıysa ona yazamayız)
    bool     hello;                  // HELLO ile kendini tanıttı mı
    uint32_t user;                   // kullanıcı kimliği (4 bayt)
    char     name[NICK_MAX + 1];     // takma ad
    char     line[160];              // telefondan gelen satırı biriktirme tamponu
    int      line_len;
} phone_t;
static phone_t s_phones[MAX_PHONES];

// ---- Onay beklenen mesajlar (gönderen kartta) ----
typedef struct {
    bool     used;
    uint16_t msg_id;
    uint32_t user;                   // mesajı gönderen kişi (sonuç ona bildirilecek)
    int64_t  deadline_us;
} pending_t;
#define PENDING_SIZE 8
static pending_t s_pending[PENDING_SIZE];

// ---- Saklanan paketler: kişi bağlı değilken gelen mesajlar ve onaylar ----
// Kişi kendini tanıtınca (HELLO) sırayla ona iletilir. RAM'de durur: kart kapanırsa silinir.
#define INBOX_TIMEOUT  0xFF          // özel tür: "TIMEOUT" bildirimi saklanıyor
typedef struct {
    bool          used;
    uint32_t      user;              // kimin için saklanıyor
    uint8_t       kind;              // MSG_TYPE_MESSAGE / ACK / STORED ya da INBOX_TIMEOUT
    int64_t       stored_us;         // ne zaman saklandı (dolunca en eskisi silinir)
    mesh_packet_t p;
} inbox_t;
static inbox_t s_inbox[INBOX_SIZE];

// ---- Gönderim sırası: radyo boşken sırayla yayılır ----
typedef struct {
    bool          used;
    int64_t       not_before_us;     // bu zamandan önce gönderme (aracılar için rastgele bekleme)
    uint32_t      order;             // aynı zamanda hazır olanlar geliş sırasıyla gitsin
    mesh_packet_t p;
} txq_t;
static txq_t    s_txq[TXQ_SIZE];
static uint32_t s_txq_order = 0;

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

// 91 baytlık paket SF9/BW125'te havada ~0,5 sn kalır. Bu sürenin çok üstünde
// TX_DONE gelmezse radyo takılmış demektir: sonsuza kadar beklemek yerine vazgeç.
#define LORA_TX_TIMEOUT_MS  2000

// Paketi gönderir. Gönderim bittiyse true, zaman aşımında false.
static bool lora_send(const uint8_t *data, int length)
{
    lora_write_reg(REG_OP_MODE, MODE_STANDBY);      // dinlemeyi bırak
    lora_write_reg(REG_FIFO_ADDR_PTR, 0x00);        // FIFO başına git
    lora_write_fifo(data, length);                  // veriyi FIFO'ya yaz
    lora_write_reg(REG_PAYLOAD_LENGTH, length);     // gönderilecek uzunluğu yaz
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // eski bayrakları temizle
    lora_write_reg(REG_OP_MODE, MODE_TX);           // gönderime başla

    int64_t deadline_us = esp_timer_get_time() + LORA_TX_TIMEOUT_MS * 1000LL;
    while ((lora_read_reg(REG_IRQ_FLAGS) & IRQ_TX_DONE) == 0) {   // gönderim bitene kadar bekle
        if (esp_timer_get_time() > deadline_us) {
            ESP_LOGE(TAG, "TX zaman asimi: TX_DONE gelmedi, gonderim iptal");
            lora_write_reg(REG_OP_MODE, MODE_STANDBY);   // gönderimi durdur
            lora_write_reg(REG_IRQ_FLAGS, 0xFF);
            return false;
        }
        vTaskDelay(pdMS_TO_TICKS(10));
    }
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);            // bayrakları temizle
    return true;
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
// Rota pakette değil. Bir kart, gördüğü her paketi kendi içindeki
// dairesel kuyruğa yazar: (kaynak MAC, mesaj no, tip). Aynı paket tekrar
// gelirse kuyrukta bulur ve atar. Kuyruk dolunca en eski kaydın üstüne yazılır.
//
// Kuyruk ne kadar büyük olmalı?
//   - Kart aynı anda tek paket duyabilir ve her paket havada ~0,5 sn kalır.
//     Yani kuyruğa en hızlı ihtimalle ~0,5 sn'de bir yeni kayıt girer.
//   - 32 kayıt en erken ~16 sn'de dolar (32 × 0,5).
//   - Bir paketin ağdaki ömrü: MAX_HOPS × atlama süresi ≈ 5 × 0,8 sn ≈ 4 sn.
//   - Kural: kuyruğun dolma süresi > paketin ömrü. 16 sn > 4 sn, güvenli.
//   - Bellek: 32 kayıt × 10 bayt = 320 bayt. ESP32'nin 520 KB RAM'i yanında önemsiz.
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
    if (type == MSG_TYPE_ACK)    return "ONAY";
    if (type == MSG_TYPE_STORED) return "SAKLANDI";
    return "MESAJ";
}

// "dogrudan geldi" ya da "2 atl. son:82C0"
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

// =====================================================================
// GÖNDERİM SIRASI: dinle, kanal boşsa konuş
// =====================================================================
//
// Neden sıra? Aynı karta 4 telefon bağlı olabilir ve aynı anda gönderebilir; üstüne kart
// başkalarının paketlerini de aktarıyor. Radyo bir anda tek paket yayabildiği için hepsi
// sıraya girer. Ana döngü her turda sıraya bakar:
//   - hazır paket yoksa (aracı beklemesi sürüyorsa) bir şey yapmaz,
//   - kanalda başka bir kartın paketi varsa bekler (çarpışma olmasın),
//   - kanal boşsa en eski hazır paketi yayar.

// Radyo şu an havada bir paket yakaladı mı? (dinleme modundayken çağrılır)
static bool lora_channel_busy(void)
{
    return (lora_read_reg(REG_MODEM_STAT) & MODEM_STAT_BUSY) != 0;
}

// Paketi sıraya koyar. delay_ms kadar sonra gönderilmeye hazır olur. Sıra doluysa false.
static bool txq_push(const mesh_packet_t *p, int delay_ms)
{
    for (int i = 0; i < TXQ_SIZE; i++) {
        if (!s_txq[i].used) {
            s_txq[i].used = true;
            s_txq[i].p = *p;
            s_txq[i].not_before_us = esp_timer_get_time() + delay_ms * 1000LL;
            s_txq[i].order = s_txq_order++;
            return true;
        }
    }
    ESP_LOGW(TAG, "Gonderim sirasi dolu, %s #%04X atildi", type_name(p->type), p->msg_id);
    return false;
}

// Paketi havaya çıkarır: önce kendi kuyruğuma ekle (geri dönerse tanıyayım), sonra yay, sonra dinle
static void mesh_send_now(mesh_packet_t *p)
{
    seen_before(p);                                 // sonucu önemli değil, amaç kuyruğa eklemek

    int64_t start_us = esp_timer_get_time();
    bool ok = lora_send((uint8_t *)p, sizeof(*p));
    int64_t airtime_ms = (esp_timer_get_time() - start_us) / 1000;
    lora_start_receive();                           // her durumda dinlemeye dön
    if (!ok) {
        // Gönderen kartta bekleyen mesajsa ACK gelmeyecek: süre dolunca telefona TIMEOUT gider.
        ESP_LOGE(TAG, "TX %s #%04X gonderilemedi", type_name(p->type), p->msg_id);
        return;
    }

    ESP_LOGI(TAG, "TX %s #%04X %08" PRIX32 "->%08" PRIX32 " hop=%d (%d bayt, %lld ms)",
             type_name(p->type), p->msg_id, p->src_user, p->dest_user,
             p->hop_count, (int)sizeof(*p), (long long)airtime_ms);
}

// Ana döngüden çağrılır: sırada hazır paket varsa ve kanal boşsa birini gönderir
static int64_t s_backoff_until_us = 0;

static void txq_service(void)
{
    int64_t now = esp_timer_get_time();
    if (now < s_backoff_until_us) {
        return;                                     // az önce kanal doluydu, biraz bekliyoruz
    }
    int best = -1;
    for (int i = 0; i < TXQ_SIZE; i++) {
        if (s_txq[i].used && now >= s_txq[i].not_before_us &&
            (best < 0 || s_txq[i].order < s_txq[best].order)) {
            best = i;
        }
    }
    if (best < 0) {
        return;                                     // hazır paket yok
    }
    if (lora_channel_busy()) {
        // Başka biri konuşuyor: 50–250 ms sonra tekrar bak (herkes aynı anda denemesin)
        s_backoff_until_us = now + (50 + esp_random() % 200) * 1000LL;
        ESP_LOGI(TAG, "Kanal dolu, gonderim bekliyor");
        return;
    }
    mesh_packet_t p = s_txq[best].p;
    s_txq[best].used = false;
    mesh_send_now(&p);
}

// =====================================================================
// KİŞİLER ve KİMLİK METİNLERİ
// =====================================================================

// Kimliği telefona yollamak için 12 haneli hex yazar ("F024F99182C0")
static void id_hex12(const uint8_t *id, char *out, int out_size)
{
    snprintf(out, out_size, "%02X%02X%02X%02X%02X%02X", id[0], id[1], id[2], id[3], id[4], id[5]);
}

// "F024F99182C0" gibi 12 haneli hex metni kart kimliğine çevirir. Hatalıysa false.
static bool hex12_to_id(const char *s, uint8_t *out)
{
    for (int i = 0; i < 12; i++) {
        if (!isxdigit((unsigned char)s[i])) {
            return false;
        }
    }
    if (s[12] != '\0' && s[12] != ' ') {
        return false;                               // 12 haneden uzun
    }
    for (int i = 0; i < ID_LEN; i++) {
        char tmp[3] = { s[2 * i], s[2 * i + 1], '\0' };
        out[i] = (uint8_t)strtoul(tmp, NULL, 16);
    }
    return !id_is_zero(out);
}

// "7A3F91C2" gibi 8 haneli hex metni kullanıcı kimliğine çevirir. Hatalıysa false.
static bool hex8_to_user(const char *s, uint32_t *out)
{
    for (int i = 0; i < 8; i++) {
        if (!isxdigit((unsigned char)s[i])) {
            return false;
        }
    }
    if (s[8] != '\0' && s[8] != ' ') {
        return false;                               // 8 haneden uzun
    }
    char tmp[9];
    memcpy(tmp, s, 8);
    tmp[8] = '\0';
    uint32_t v = (uint32_t)strtoul(tmp, NULL, 16);
    if (v == 0 || v == 0xFFFFFFFFu) {
        return false;                               // 0 ve FFFFFFFF ayrılmış
    }
    *out = v;
    return true;
}

// Takma adı temizler: sadece görünür ASCII, en fazla NICK_MAX karakter.
// '|' karakteri MSG satırında ad ile metni ayırdığı için adda '?' olur.
static void clean_name(const char *in, char *out, int out_size)
{
    int j = 0;
    for (int i = 0; in[i] != '\0' && j < out_size - 1 && j < NICK_MAX; i++) {
        unsigned char c = (unsigned char)in[i];
        out[j++] = (c >= 32 && c < 127 && c != '|') ? (char)c : '?';
    }
    while (j > 0 && out[j - 1] == ' ') j--;         // sondaki boşlukları at
    out[j] = '\0';
    if (j == 0) {
        snprintf(out, out_size, "isimsiz");
    }
}

static phone_t *phone_by_conn(uint16_t conn)
{
    for (int i = 0; i < MAX_PHONES; i++) {
        if (s_phones[i].used && s_phones[i].conn == conn) return &s_phones[i];
    }
    return NULL;
}

// Bu karta bağlı ve kendini tanıtmış kişi
static phone_t *phone_by_user(uint32_t user)
{
    for (int i = 0; i < MAX_PHONES; i++) {
        if (s_phones[i].used && s_phones[i].hello && s_phones[i].user == user) return &s_phones[i];
    }
    return NULL;
}

static int phone_count(void)
{
    int n = 0;
    for (int i = 0; i < MAX_PHONES; i++) {
        if (s_phones[i].used && s_phones[i].hello) n++;
    }
    return n;
}

static int inbox_count(void)
{
    int n = 0;
    for (int i = 0; i < INBOX_SIZE; i++) {
        if (s_inbox[i].used) n++;
    }
    return n;
}

// Ana ekran: kaç kişi bağlı, kaç mesaj saklanıyor
static void show_home(void)
{
    char l4[32];
    snprintf(l4, sizeof(l4), "Tel:%d  Saklanan:%d", phone_count(), inbox_count());
    display_show("DUGUM - dinliyor", "MAC:", s_full_id, l4);
}

// =====================================================================
// BLE: telefonlarla bağlantı (Nordic UART Service, aynı anda birden fazla)
// =====================================================================
//
// NimBLE kendi görevinde (task) çalışır. Oradan gelen her şeyi (bağlandı, koptu,
// bildirim açıldı, yazı geldi) bir kuyruğa koyuyoruz; ana döngü sırası gelince işliyor.
// Böylece telefon tablosu, LoRa ve ekran sadece ana döngüden kullanılıyor, çakışma olmuyor.

// NUS UUID'leri (veri sayfası gösteriminin bayt bayt TERSİ yazılır)
static const ble_uuid128_t NUS_SVC_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x01, 0x00, 0x40, 0x6E);
static const ble_uuid128_t NUS_RX_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x02, 0x00, 0x40, 0x6E);
static const ble_uuid128_t NUS_TX_UUID = BLE_UUID128_INIT(
    0x9E, 0xCA, 0xDC, 0x24, 0x0E, 0xE5, 0xA9, 0xE0, 0x93, 0xF3, 0xA3, 0xB5, 0x03, 0x00, 0x40, 0x6E);

static uint16_t s_tx_handle;                // TX karakteristiğinin numarası (NimBLE doldurur)
static uint8_t  s_own_addr_type;
static volatile int s_conn_count = 0;       // şu an kaç bağlantı var (sadece NimBLE görevi değiştirir)

enum { EV_CONNECT, EV_DISCONNECT, EV_SUBSCRIBE, EV_DATA };

typedef struct {
    uint8_t  kind;                          // olayın türü
    uint8_t  notify;                        // EV_SUBSCRIBE: bildirim açık mı
    uint16_t conn;                          // hangi bağlantı
    uint16_t len;                           // EV_DATA: kaç bayt
    char     data[128];                     // EV_DATA: gelen baytlar
} ble_event_t;
static QueueHandle_t s_ble_queue;

static void ble_advertise(void);

static void ble_push(uint8_t kind, uint16_t conn, uint8_t notify)
{
    ble_event_t ev = { .kind = kind, .conn = conn, .notify = notify };
    xQueueSend(s_ble_queue, &ev, 0);
}

// Bir telefona bir satır gönderir. Telefon yazılabilir durumda değilse false döner
// (o zaman çağıran taraf mesajı saklayabilir).
static bool ble_send_to(const phone_t *ph, const char *line)
{
    if (ph == NULL || !ph->used || !ph->notify) {
        return false;
    }
    struct os_mbuf *om = ble_hs_mbuf_from_flat(line, strlen(line));
    if (om == NULL) {
        return false;
    }
    if (ble_gatts_notify_custom(ph->conn, s_tx_handle, om) != 0) {
        return false;
    }
    ESP_LOGI(TAG, "BLE>[%d] %s", ph->conn, line);
    return true;
}

// Telefon RX karakteristiğine yazınca NimBLE bunu çağırır: yazıyı kuyruğa koy
static int nus_access(uint16_t conn_handle, uint16_t attr_handle,
                      struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR) {
        return BLE_ATT_ERR_UNLIKELY;                       // TX okunmaz, sadece bildirim
    }
    ble_event_t ev = { .kind = EV_DATA, .conn = conn_handle };
    uint16_t len = 0;
    if (ble_hs_mbuf_to_flat(ctxt->om, ev.data, sizeof(ev.data) - 1, &len) != 0) {
        return BLE_ATT_ERR_UNLIKELY;
    }
    ev.len = len;
    xQueueSend(s_ble_queue, &ev, 0);
    return 0;
}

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
            { 0 },
        },
    },
    { 0 },
};

// Bağlantı olayları (NimBLE görevinde çalışır: sadece kuyruğa yaz ve yayını yönet)
static int gap_event(struct ble_gap_event *event, void *arg)
{
    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status == 0) {
            s_conn_count++;
            ble_push(EV_CONNECT, event->connect.conn_handle, 0);
            ESP_LOGI(TAG, "BLE: telefon baglandi (%d/%d)", s_conn_count, MAX_PHONES);
        }
        if (s_conn_count < MAX_PHONES) {
            ble_advertise();                               // yer varsa başkaları da görsün
        }
        break;
    case BLE_GAP_EVENT_DISCONNECT:
        if (s_conn_count > 0) s_conn_count--;
        ble_push(EV_DISCONNECT, event->disconnect.conn.conn_handle, 0);
        ESP_LOGI(TAG, "BLE: telefon koptu (%d/%d)", s_conn_count, MAX_PHONES);
        ble_advertise();                                   // yer açıldı, tekrar görünür ol
        break;
    case BLE_GAP_EVENT_SUBSCRIBE:
        if (event->subscribe.attr_handle == s_tx_handle) {
            ble_push(EV_SUBSCRIBE, event->subscribe.conn_handle, event->subscribe.cur_notify);
        }
        break;
    case BLE_GAP_EVENT_ADV_COMPLETE:
        if (s_conn_count < MAX_PHONES) {
            ble_advertise();
        }
        break;
    default:
        break;
    }
    return 0;
}

// Reklam: ad "ESP-XXXX" + üretici verisi (0xFFFF + 6 bayt kart kimliği)
static void ble_advertise(void)
{
    static uint8_t mfg[2 + ID_LEN];
    mfg[0] = 0xFF;
    mfg[1] = 0xFF;
    memcpy(&mfg[2], s_my_id, ID_LEN);

    struct ble_hs_adv_fields fields = {0};
    fields.flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP;
    fields.name = (uint8_t *)s_my_name;
    fields.name_len = strlen(s_my_name);
    fields.name_is_complete = 1;
    fields.mfg_data = mfg;
    fields.mfg_data_len = sizeof(mfg);
    ble_gap_adv_set_fields(&fields);

    struct ble_gap_adv_params params = {0};
    params.conn_mode = BLE_GAP_CONN_MODE_UND;
    params.disc_mode = BLE_GAP_DISC_MODE_GEN;
    ble_gap_adv_start(s_own_addr_type, NULL, BLE_HS_FOREVER, &params, gap_event, NULL);
    // Zaten yayın yapıyorsa hata döner; sorun değil, yayın sürüyor demektir.
}

static void ble_on_sync(void)
{
    ble_hs_util_ensure_addr(0);
    ble_hs_id_infer_auto(0, &s_own_addr_type);
    ble_advertise();
    ESP_LOGI(TAG, "BLE: yayin basladi (%s)", s_my_name);
}

static void ble_host_task(void *param)
{
    nimble_port_run();
    nimble_port_freertos_deinit();
}

static void ble_start(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        nvs_flash_erase();
        nvs_flash_init();
    }
    s_ble_queue = xQueueCreate(16, sizeof(ble_event_t));

    ESP_ERROR_CHECK(nimble_port_init());
    ble_hs_cfg.sync_cb = ble_on_sync;
    ble_svc_gap_init();
    ble_svc_gatt_init();
    ble_gatts_count_cfg(s_gatt_svcs);
    ble_gatts_add_svcs(s_gatt_svcs);
    ble_svc_gap_device_name_set(s_my_name);
    nimble_port_freertos_init(ble_host_task);
}

// =====================================================================
// ONAY BEKLEYEN MESAJLAR (gönderen kartta)
// =====================================================================

static bool pending_has_space(void)
{
    for (int i = 0; i < PENDING_SIZE; i++) {
        if (!s_pending[i].used) return true;
    }
    return false;
}

static void pending_add(uint16_t msg_id, uint32_t user)
{
    for (int i = 0; i < PENDING_SIZE; i++) {
        if (!s_pending[i].used) {
            s_pending[i] = (pending_t){ .used = true, .msg_id = msg_id, .user = user,
                                        .deadline_us = esp_timer_get_time() + ACK_TIMEOUT_MS * 1000LL };
            return;
        }
    }
}

// ACK ya da STORED geldi: artık süre sayılmaz
static void pending_done(uint16_t msg_id, uint32_t user)
{
    for (int i = 0; i < PENDING_SIZE; i++) {
        if (s_pending[i].used && s_pending[i].msg_id == msg_id && s_pending[i].user == user) {
            s_pending[i].used = false;
        }
    }
}

static bool txq_has_space(void)
{
    for (int i = 0; i < TXQ_SIZE; i++) {
        if (!s_txq[i].used) return true;
    }
    return false;
}

// =====================================================================
// SAKLAMA KUTUSU: bağlı olmayan kişiye gelenler
// =====================================================================

static void inbox_put(uint32_t user, uint8_t kind, const mesh_packet_t *p)
{
    int slot = -1, oldest = 0;
    for (int i = 0; i < INBOX_SIZE; i++) {
        if (!s_inbox[i].used) { slot = i; break; }
        if (s_inbox[i].stored_us < s_inbox[oldest].stored_us) oldest = i;
    }
    if (slot < 0) {
        ESP_LOGW(TAG, "Saklama kutusu dolu: en eski kayit silindi");
        slot = oldest;
    }
    s_inbox[slot].used      = true;
    s_inbox[slot].user      = user;
    s_inbox[slot].kind      = kind;
    s_inbox[slot].stored_us = esp_timer_get_time();
    s_inbox[slot].p         = *p;
    ESP_LOGI(TAG, "  -> %08" PRIX32 " bagli degil, %s saklandi (%d/%d)",
             user, kind == INBOX_TIMEOUT ? "TIMEOUT" : type_name(kind), inbox_count(), INBOX_SIZE);
    show_home();
}

// =====================================================================
// TELEFONA YAZILAN SATIRLAR
// =====================================================================

// MSG <no> <kimden> <kart> <atlama> <son aktaran|-> <ad>|<metin>
static bool send_msg_line(const phone_t *ph, const mesh_packet_t *p)
{
    char card12[16], relay12[16], line[160];
    id_hex12(p->source_id, card12, sizeof(card12));
    if (p->hop_count == 0 || id_is_zero(p->relay_id)) {
        snprintf(relay12, sizeof(relay12), "-");
    } else {
        id_hex12(p->relay_id, relay12, sizeof(relay12));
    }
    snprintf(line, sizeof(line), "MSG %04X %08" PRIX32 " %s %d %s %s|%s\n",
             p->msg_id, p->src_user, card12, p->hop_count, relay12, p->name, p->text);
    return ble_send_to(ph, line);
}

// Onay / saklandı / zaman aşımı satırı (gönderen kişinin telefonuna)
static bool send_status_line(const phone_t *ph, uint8_t kind, const mesh_packet_t *p)
{
    char line[64];
    if (kind == MSG_TYPE_ACK) {
        snprintf(line, sizeof(line), "ACK %04X %08" PRIX32 " %d %s\n",
                 p->msg_id, p->src_user, p->hop_count, p->name);
    } else if (kind == MSG_TYPE_STORED) {
        snprintf(line, sizeof(line), "STORED %04X %08" PRIX32 " %d\n",
                 p->msg_id, p->src_user, p->hop_count);
    } else {
        snprintf(line, sizeof(line), "TIMEOUT %04X\n", p->msg_id);
    }
    return ble_send_to(ph, line);
}

// =====================================================================
// PAKETİ YÖNLENDİRME
// =====================================================================

static void deliver_local(const mesh_packet_t *p);

// Hedef kart bensem doğrudan teslim et, değilse gönderim sırasına koy
static void route(const mesh_packet_t *p, int delay_ms)
{
    if (id_equal(p->dest_id, s_my_id)) {
        deliver_local(p);
    } else {
        txq_push(p, delay_ms);
    }
}

// Gelen mesaja cevap paketi (ACK ya da STORED): mesajın geldiği karta ve kişiye geri gider
static void send_reply(const mesh_packet_t *m, uint8_t type, const char *my_user_name)
{
    mesh_packet_t r = {0};
    r.type      = type;
    r.msg_id    = m->msg_id;                    // aynı numara: hangi mesajın cevabı olduğu belli
    id_copy(r.source_id, s_my_id);
    id_copy(r.dest_id, m->source_id);           // mesajı gönderen karta
    r.src_user  = m->dest_user;                 // cevaplayan: alıcı kişi
    r.dest_user = m->src_user;                  // gönderen kişiye
    r.hop_count = 0;
    snprintf(r.name, sizeof(r.name), "%s", my_user_name);
    route(&r, 100 + esp_random() % 400);        // aracılarla çarpışmasın diye kısa bekleme
}

// Mesajı bağlı kişiye verir, ekranda gösterir ve ACK yollar. Kişi yazılamazsa false.
static bool hand_message_to_phone(phone_t *ph, const mesh_packet_t *p)
{
    if (!send_msg_line(ph, p)) {
        return false;
    }
    char l1[40], l2[40], l3[40], info[32];
    snprintf(l1, sizeof(l1), "%.9s>%.9s", p->name, ph->name);
    text_slice(p->text, 0,  l2, sizeof(l2));
    text_slice(p->text, 21, l3, sizeof(l3));
    hop_info(p, info, sizeof(info));
    display_show(l1, l2, l3, info);
    send_reply(p, MSG_TYPE_ACK, ph->name);
    return true;
}

// Bu karta gelmiş paket (LoRa'dan ya da aynı karttaki bir telefondan)
static void deliver_local(const mesh_packet_t *p)
{
    phone_t *ph = phone_by_user(p->dest_user);

    if (p->type == MSG_TYPE_MESSAGE) {
        if (ph != NULL && hand_message_to_phone(ph, p)) {
            return;
        }
        // Kişi bu karta bağlı değil: sakla, gönderene "bekliyor" de
        inbox_put(p->dest_user, MSG_TYPE_MESSAGE, p);
        send_reply(p, MSG_TYPE_STORED, "");
        char l2[40];
        snprintf(l2, sizeof(l2), "%.9s>%08" PRIX32, p->name, p->dest_user);
        display_show("MESAJ SAKLANDI", l2, "kisi bagli degil", "baglaninca iletilecek");
        return;
    }

    // ACK ya da STORED: bu karttaki birinin mesajının sonucu
    pending_done(p->msg_id, p->dest_user);
    if (ph == NULL || !send_status_line(ph, p->type, p)) {
        inbox_put(p->dest_user, p->type, p);
    }
    if (p->type == MSG_TYPE_ACK) {
        char l2[40], info[32];
        snprintf(l2, sizeof(l2), "#%04X > %.12s", p->msg_id, p->name);
        hop_info(p, info, sizeof(info));
        display_show("MESAJ ULASTI", l2, "onay yolu:", info);
    }
}

// Kişi bağlanınca (HELLO) onun için saklananları eskiden yeniye iletir. Kaç tane iletildi?
static int inbox_flush(phone_t *ph)
{
    int delivered = 0;
    while (1) {
        int pick = -1;
        for (int i = 0; i < INBOX_SIZE; i++) {
            if (s_inbox[i].used && s_inbox[i].user == ph->user &&
                (pick < 0 || s_inbox[i].stored_us < s_inbox[pick].stored_us)) {
                pick = i;
            }
        }
        if (pick < 0) {
            break;                                  // bu kişi için saklanan kalmadı
        }
        inbox_t *e = &s_inbox[pick];
        bool ok;
        if (e->kind == MSG_TYPE_MESSAGE) {
            ok = hand_message_to_phone(ph, &e->p);  // iletir ve gönderene ACK yollar
        } else {
            ok = send_status_line(ph, e->kind, &e->p);
        }
        if (!ok) {
            break;                                  // telefon yazılamıyor: kalsın, sonra denenir
        }
        e->used = false;
        delivered++;
    }
    return delivered;
}

// =====================================================================
// TELEFONDAN GELEN KOMUTLAR
// =====================================================================

static void handle_command(phone_t *ph, char *line)
{
    ESP_LOGI(TAG, "BLE<[%d] %s", ph->conn, line);
    char reply[96];

    // ---- HELLO <kişi> <ad>: kendini tanıt ----
    if (strncmp(line, "HELLO ", 6) == 0) {
        uint32_t user;
        if (!hex8_to_user(line + 6, &user)) {
            ble_send_to(ph, "ERR kimlik hatali\n");
            return;
        }
        phone_t *other = phone_by_user(user);
        if (other != NULL && other != ph) {
            // Aynı kişi yeniden bağlandı ama eski bağlantı henüz düşmedi
            // (Bluetooth kopmayı birkaç saniye geç fark eder):
            // eskisini kapat, yenisini kabul et (bir kişi = bir telefon).
            // Eski bağlantının "koptu" olayı sonra gelince phone_by_conn onu bulamaz, yok sayılır.
            ESP_LOGW(TAG, "%08" PRIX32 " yeniden baglandi, eski baglanti kapatiliyor", user);
            ble_gap_terminate(other->conn, BLE_ERR_REM_USER_CONN_TERM);
            memset(other, 0, sizeof(*other));
        }
        const char *name = line + 6 + 8;
        while (*name == ' ') name++;
        ph->user  = user;
        ph->hello = true;
        clean_name(name, ph->name, sizeof(ph->name));

        char card12[16];
        id_hex12(s_my_id, card12, sizeof(card12));
        snprintf(reply, sizeof(reply), "ID %s %08" PRIX32 "\n", card12, user);
        ble_send_to(ph, reply);                     // 1) tamam, seni tanıdım
        if (inbox_flush(ph) == 0) {                 // 2) sen yokken gelenler
            show_home();                            //    hiç yoksa ana ekran
        }
        return;
    }

    if (!ph->hello) {
        ble_send_to(ph, "ERR once HELLO\n");
        return;
    }

    // ---- SEND <kart> <kişi> <metin>: mesaj gönder ----
    if (strncmp(line, "SEND ", 5) == 0) {
        uint8_t  dest_card[ID_LEN];
        uint32_t dest_user;
        const char *s = line + 5;
        if (!hex12_to_id(s, dest_card)) {
            ble_send_to(ph, "ERR kart hatali\n");
            return;
        }
        s += 12;
        while (*s == ' ') s++;
        if (!hex8_to_user(s, &dest_user)) {
            ble_send_to(ph, "ERR kisi hatali\n");
            return;
        }
        const char *text = s + 8;
        while (*text == ' ') text++;
        if (*text == '\0') {
            ble_send_to(ph, "ERR metin bos\n");
            return;
        }
        bool same_card = id_equal(dest_card, s_my_id);
        if (same_card && dest_user == ph->user) {
            ble_send_to(ph, "ERR kendine mesaj\n");
            return;
        }
        if (!same_card && (!pending_has_space() || !txq_has_space())) {
            ble_send_to(ph, "ERR kart mesgul\n");
            return;
        }

        mesh_packet_t msg = {0};
        msg.type      = MSG_TYPE_MESSAGE;
        msg.msg_id    = s_next_msg_id++;
        id_copy(msg.source_id, s_my_id);
        id_copy(msg.dest_id, dest_card);
        msg.src_user  = ph->user;
        msg.dest_user = dest_user;
        msg.hop_count = 0;
        snprintf(msg.name, sizeof(msg.name), "%s", ph->name);
        snprintf(msg.text, sizeof(msg.text), "%s", text);   // 47 karakterde kesilir

        // Önce SENT: telefon mesaj numarasını öğrensin (sonraki ACK/STORED bu numarayla gelir)
        char card12[16];
        id_hex12(dest_card, card12, sizeof(card12));
        snprintf(reply, sizeof(reply), "SENT %04X %s %08" PRIX32 "\n", msg.msg_id, card12, dest_user);
        ble_send_to(ph, reply);

        char l1[40], l2[40], l3[40], dshort[8];
        id_short(dest_card, dshort, sizeof(dshort));
        snprintf(l1, sizeof(l1), "%.9s>%s", ph->name, dshort);
        snprintf(l2, sizeof(l2), "%.21s", text);
        snprintf(l3, sizeof(l3), "Gonderildi #%04X", msg.msg_id);

        if (same_card) {
            // Alıcı bu kartta (yakındaki biri): radyoya hiç çıkmadan teslim et ya da sakla
            display_show(l1, l2, l3, "ayni kart");
            deliver_local(&msg);
            return;
        }

        pending_add(msg.msg_id, ph->user);
        txq_push(&msg, 0);                          // kanal boşalınca yayılır
        display_show(l1, l2, l3, "Onay bekleniyor...");
        return;
    }

    ble_send_to(ph, "ERR bilinmeyen komut\n");
}

// Kuyruktan gelen BLE olaylarını işler (ana döngüden çağrılır)
static void process_ble_events(void)
{
    ble_event_t ev;
    while (xQueueReceive(s_ble_queue, &ev, 0) == pdTRUE) {
        phone_t *ph = phone_by_conn(ev.conn);

        if (ev.kind == EV_CONNECT) {
            for (int i = 0; i < MAX_PHONES; i++) {
                if (!s_phones[i].used) {
                    s_phones[i] = (phone_t){ .used = true, .conn = ev.conn };
                    break;
                }
            }
        } else if (ev.kind == EV_DISCONNECT) {
            if (ph != NULL) {
                memset(ph, 0, sizeof(*ph));         // yer boşaldı; ona gelenler artık saklanır
                show_home();
            }
        } else if (ev.kind == EV_SUBSCRIBE) {
            if (ph != NULL) ph->notify = ev.notify;
        } else if (ev.kind == EV_DATA && ph != NULL) {
            for (int i = 0; i < ev.len; i++) {
                char c = ev.data[i];
                if (c == '\r') continue;
                if (c != '\n') {
                    if (ph->line_len < (int)sizeof(ph->line) - 1) {
                        ph->line[ph->line_len++] = c;   // satır bitene kadar biriktir
                    }
                    continue;
                }
                ph->line[ph->line_len] = '\0';
                ph->line_len = 0;
                handle_command(ph, ph->line);
            }
        }
    }
}

// =====================================================================
// MESH: LoRa paketi geldiğinde verilen karar
// =====================================================================

// Aracı olarak paketi tekrar yayar (atlama hakkı varsa)
static void relay_packet(const mesh_packet_t *p, int rssi)
{
    if (p->hop_count >= MAX_HOPS) {
        ESP_LOGW(TAG, "  -> atlama siniri doldu (%d), paket olur", p->hop_count);
        return;
    }
    char l3[40], l4[40], dshort[8];
    id_short(p->dest_id, dshort, sizeof(dshort));
    snprintf(l3, sizeof(l3), "%s > kart %s", type_name(p->type), dshort);
    snprintf(l4, sizeof(l4), "%ddBm aktariliyor", rssi);
    display_show("Paket var, hedef", "ben degilim", l3, l4);

    mesh_packet_t relay = *p;
    relay.hop_count++;                              // bir atlama daha
    id_copy(relay.relay_id, s_my_id);               // son aktaran: ben
    ESP_LOGI(TAG, "  -> aracilik: hop=%d", relay.hop_count);
    txq_push(&relay, 100 + esp_random() % 400);     // diğer aracılarla çarpışmasın
}

static void handle_packet(mesh_packet_t *p, int rssi)
{
    char info[32];
    hop_info(p, info, sizeof(info));
    ESP_LOGI(TAG, "RX %s #%04X %08" PRIX32 "->%08" PRIX32 " (%s) rssi=%d",
             type_name(p->type), p->msg_id, p->src_user, p->dest_user, info, rssi);

    bool for_me = id_equal(p->dest_id, s_my_id);

#if TEST_IGNORE_DIRECT
    // Masa testi: paket bana gelmiş ama hiç aktarılmamış = kaynaktan doğrudan duydum. Yok say.
    // Kuyruğa eklemeden çıkıyoruz ki aracıdan gelen kopya kabul edilsin.
    if (for_me && p->hop_count == 0) {
        ESP_LOGW(TAG, "  -> test kurali: dogrudan gelen %s yok sayildi", type_name(p->type));
        return;
    }
#endif

    // ---- 1. Kopya kontrolü ----
    if (seen_before(p)) {
        ESP_LOGI(TAG, "  -> daha once goruldu, atildi");
        return;
    }

    // ---- 2. Hedef kart ben miyim? ----
    if (for_me) {
        deliver_local(p);
        return;
    }

    // ---- 3. Aracıyım ----
    relay_packet(p, rssi);
}

// =====================================================================
// ANA PROGRAM
// =====================================================================

void app_main(void)
{
    ekran_baslat();

    // Kart kimliği: MAC adresinin tamamı (6 bayt)
    esp_read_mac(s_my_id, ESP_MAC_WIFI_STA);
    char short_id[8];
    id_short(s_my_id, short_id, sizeof(short_id));
    id_full(s_my_id, s_full_id, sizeof(s_full_id));
    snprintf(s_my_name, sizeof(s_my_name), "ESP-%s", short_id);
    ESP_LOGW(TAG, "  -> MAC (kart kimligi): %s, paket=%d bayt", s_full_id, (int)sizeof(mesh_packet_t));

    lora_init();
    lora_start_receive();

    // Mesaj numarası rastgele başlasın: kart reset'lenince eski numaralarla karışmasın
    s_next_msg_id = lora_random16() ^ (esp_random() & 0xFFFF);

    ble_start();
    show_home();

    uint8_t rx_buffer[255];

    while (1) {
        // ---- 1. LoRa paketi geldi mi? ----
        int rssi = 0;
        float snr = 0;
        int length = lora_receive(rx_buffer, sizeof(rx_buffer), &rssi, &snr);
        if (length == sizeof(mesh_packet_t)) {      // tam 91 bayt: bizim paketimiz
            mesh_packet_t p;
            memcpy(&p, rx_buffer, sizeof(p));
            p.name[sizeof(p.name) - 1] = '\0';      // havadan gelen metin '\0' ile bitmeyebilir
            p.text[sizeof(p.text) - 1] = '\0';
            handle_packet(&p, rssi);
        } else if (length == -1) {
            ESP_LOGW(TAG, "RX CRC hatasi (bozuk paket)");
        } else if (length > 0) {
            ESP_LOGW(TAG, "RX beklenmeyen uzunluk: %d bayt", length);
        }

        // ---- 2. Telefonlardan olay / komut var mı? ----
        process_ble_events();

        // ---- 3. Sonucu gecikmiş mesajlar ----
        int64_t now = esp_timer_get_time();
        for (int i = 0; i < PENDING_SIZE; i++) {
            if (s_pending[i].used && now >= s_pending[i].deadline_us) {
                s_pending[i].used = false;
                mesh_packet_t t = {0};
                t.msg_id = s_pending[i].msg_id;
                phone_t *ph = phone_by_user(s_pending[i].user);
                if (ph == NULL || !send_status_line(ph, INBOX_TIMEOUT, &t)) {
                    inbox_put(s_pending[i].user, INBOX_TIMEOUT, &t);
                }
                ESP_LOGW(TAG, "Mesaj #%04X icin cevap gelmedi", s_pending[i].msg_id);
            }
        }

        // ---- 4. Sırada bekleyen paket varsa ve kanal boşsa gönder ----
        txq_service();

        vTaskDelay(pdMS_TO_TICKS(10));
    }
}