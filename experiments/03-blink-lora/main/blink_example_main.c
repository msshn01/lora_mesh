/* LoRa Mesh – konumlu (coğrafi) yönlendirme + taşınan kişiler + rehber + kart kurulumu (11)

   Üç karta da AYNI kod yüklenir. Her kart bir "merkez": en fazla MAX_PHONES telefon
   aynı anda Bluetooth ile bağlanabilir.

   Adres = KART + KİŞİ (+ kartın KONUMU):
     - Telefon uygulamada takma ad girer, uygulama 4 baytlık kullanıcı kimliği üretir (ör. 7A3F91C2)
       ve karta bağlanınca "HELLO 7A3F91C2 Ali" diye kendini tanıtır.
     - Her kartın sabit bir konumu var (telefondan SETLOC ile bir kez yazılır, NVS'te kalır).
     - Gönderen, alıcının KART kimliğini, KİŞİ kimliğini ve kartın KONUMUNU bilir
       (kimlik paylaşımında gelir) ve mesajla birlikte karta verir.

   Coğrafi yayılma (yol tablosu YOK, hiçbir kart başka kartların konumunu tutmaz):
     - Paket, hedef kartın konumunu ve onu SON YAYAN kartın konumunu taşır.
     - Paketi duyan kart: "hedefe benim uzaklığım, son yayanınkinden kısa mı?"
         evet -> yaklaşıyorum: aktarırım. Ne kadar yakınsam o kadar KISA beklerim.
         hayır -> uzaklaşıyorum: susarım.
     - İlk yayında aday yalnız "birbirini duyan" alandaki kartlardır: yayandan hedef yönünde
       R/2 ilerideki nokta merkezli, R/2 yarıçaplı daire (R = duyulan komşulardan tahmin edilen
       menzil; bilinmiyorsa ±30° dilim). Birbirini duymayan iki aday ikisi birden aktarıp yolu
       çoğaltmasın diye. Alan boşsa yeniden yayında (TEKRAR) yaklaşan herkes aday olur.
     - Beklerken aynı paketi hedefe benden daha yakın bir kartın yaydığını duyarsam
       kendi kopyamı iptal ederim (susturma). Böylece her adımda pratikte tek kart konuşur.
     - Örtük onay: paketi yayan kart, bir sonraki kartın aynı paketi yaydığını (ya da aynı paketi
       hedefe kendisinden yakın bir kartın yaydığını) duyar. Duymazsa paketi en fazla HOP_RETRIES
       kez yeniden yayar. Son kart (hedef) aktarmadığı için yerine kısa bir HOPACK yollar; paketin
       yayandan ileride bir kopyasını duymuş kart da yeniden yayına HOPACK verebilir.
     - Boşluk: hedefe yakın komşusu olmayan kart (yeniden yayınlar da sonuçsuz) paketi KENDİSİ
       şeritli taşkına çevirir; taşkın engelin etrafından dolanır.
     - Gönderen kart cevap (ACK/STORED) alamazsa mesajı BİR KEZ taşkınla yeniden yollar.
       Bu taşkın kaynak ile hedef arasındaki ŞERİTLE sınırlıdır (elips): şehrin
       öbür ucundaki kartlar karışmaz. Bekleme süresi hedefe olan mesafeye göre hesaplanır.
     - Konumu bilinmeyen hedefe sınırlı atlamalı (FLOOD_MAX_HOPS) taşkınla gidilir.
     - Taşkında da aynı kopyayı FLOOD_SUPPRESS_COUNT kez duyan kart kendi kopyasını iptal eder.
     - Bu kurallar tools/meshsim simülatöründe (aynı kod, sanal radyo) ölçülerek seçildi.

   Radyo payı:
     - SF8 (SF9'a göre paketler havada ~%45 daha kısa kalır; yoğun ağda daha verimli).
     - Göndermeden önce CAD (kanal etkinliği algılama) ile kanal dinlenir.
     - Görev döngüsü (duty cycle) sayılır: DUTY_PERCENT aşılmaz, yük artınca önce
       taşkın aktarmaları bırakılır.

   Taşınan kişi (Mobile IP'deki "ev ajanı" fikri):
     - Kişi başka karta bağlanınca telefonu yeni karta önceki kartını söyler (PREV).
     - Yeni kart eski karta MOVED paketi yollar: "bu kişi artık bende".
     - Eski kart kişiyi not eder (yönlendirme kaydı), onun için sakladıklarını yeni karta aktarır,
       sonra gelen mesajları da yeni karta yönlendirir. Yeni karta MOVED_ACK ile cevap verir;
       cevap gelmezse yeni kart bir kez daha (şeritli taşkınla) dener, sonra telefona
       MOVEFAIL der. Telefon o kartı "haber verilecekler" listesinde tutar, sonra tekrar dener.
     - Yeni kart teslim edince ACK'te KENDİ kimliğini ve konumunu yollar; gönderenin telefonu
       kişinin kartını günceller ve sonraki mesajlar doğrudan yeni karta gider (eski kart aradan çıkar).

   Masa testi: kartlar yan yanayken herkes herkesi duyar. SETRANGE ile "sanal menzil" verilirse,
   konuma göre bu mesafeden uzaktaki karttan gelen paketler duyulmamış sayılır.

   Kart kurulumu (yönetici): ilk açılışta ekranda 6 haneli KURULUM KODU görünür. Kodu bilen
   telefon kartı kurar ve yönetici şifresini belirler (kart şifreyi değil SHA-256 özetini tutar).
   Konum, menzil ve yer adı yalnızca yönetici girişiyle değişir. Giriş tek kullanımlık sayıyla
   (CHAL) yapılır, şifre havadan geçmez. 5 yanlış denemede 5 dk kilit. BOOT düğmesi 5 sn basılı
   tutulursa şifre sıfırlanır (karta fiziksel erişimi olan sıfırlayabilir).

   Coğrafi rehber: ad -> şehir içinde sabit iki nokta (özet). Kayıt ve arama o noktalara coğrafi
   yoldan gider; noktaya en yakın kart (sonraki kartı duyamayan) rehber görevi görür. Aramada
   yalnız ~1 km'ye yuvarlanmış konum döner; kişinin kartı ancak tanışma isteği kabul edilince öğrenilir.

   Telefon <-> kart komutları (Nordic UART Service, düz metin, her satır '\n' ile biter).
   Konumlar ondalık derece (41.015137), bilinmiyorsa "-". Her komut TAM BİR cevap alır (OK/ID/SENT/ERR).
     Telefon -> kart:
       HELLO <KISI_8HEX> <takma ad>                           kendini tanıt (ad en fazla 12)
       SEND <KART_12HEX> <KISI_8HEX> <ENLEM> <BOYLAM> <metin> mesaj gönder (en fazla 47 karakter)
       PREV <KART_12HEX> <ENLEM> <BOYLAM>                     önceki kartım buydu (taşındım)
       CHAL                                                   yönetici girişi için tek kullanımlık sayı iste
       CLAIM <KOD_6> <OZET_64HEX>                             kartı kur (özet = SHA256(tuz||şifre))
       ADMIN <CEVAP_64HEX>                                    yönetici girişi (cevap = SHA256(sayı||özet))
       SETPASS <OZET_64HEX>                                   şifre değiştir            (yönetici)
       SETLABEL <yer adı> | SETLABEL -                        kartın yer adı            (yönetici)
       SETLOC <ENLEM> <BOYLAM>   |  SETLOC -                  bu kartın konumu          (yönetici)
       SETRANGE <METRE>                                       sanal menzil, 0 = kapalı  (yönetici)
       DIRREG | DIRDEL <ad>                                   adımla rehbere kaydol / kaydı sil
       DIRFIND <ad>                                           rehberde ara (en sık 5 sn'de bir)
       INTRO <KISI_8HEX> <onun adı>|<mesaj>                   tanışma isteği (rehber üzerinden)
     Kart -> telefon:
       ID <KART_12HEX> <KISI_8HEX> <ENLEM> <BOYLAM> <MENZIL> <KURULU 0/1> <yer adı|->
                                                              HELLO kabul edildi
       CHAL <TUZ_32HEX> <SAYI_32HEX> <KURULU 0/1>
       OK <KOMUT> ...                                         komut kabul edildi
       DIRRES <N> [<KISI_8HEX> <ENLEM> <BOYLAM> <SAAT>]... <ad>   arama sonucu (konum ~1 km)
       INTRO <KIMDEN_8HEX> <KART_12HEX> <ENLEM> <BOYLAM> <ad>|<mesaj>   tanışma isteği geldi
       MOVED <KART_12HEX> | MOVEFAIL <KART_12HEX>             eski kart taşınmayı kaydetti / cevap vermedi
       SENT <MSGID_4HEX> <KART_12HEX> <KISI_8HEX>             kart mesajı aldı, sıraya koydu  (✓)
       STORED <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <KART_12HEX> <ENLEM> <BOYLAM>
                                                              alıcının kartında bekliyor
       ACK <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <KART_12HEX> <ENLEM> <BOYLAM> <ad>
                                                              alıcının telefonuna ulaştı      (✓✓)
                                                              (KART = teslim eden, yani kişinin GÜNCEL kartı)
       TIMEOUT <MSGID_4HEX>                                   iki denemede de cevap gelmedi
       MSG <MSGID_4HEX> <KIMDEN_8HEX> <KART_12HEX> <ATLAMA> <SON_AKTARAN_12HEX|-> <ENLEM> <BOYLAM> <ad>|<metin>
       ERR <aciklama>

   Karar sırası (her kart, her LoRa paketi için):
     0. Sanal menzil açıksa ve paketi yayan kart menzil dışındaysa -> duymamış say
     1. (kart, mesaj no, tür, bacak) daha önce görüldü mü? -> evet: at (bekleyen kopyamı gerekirse sustur)
     2. Hedef kart ben miyim?
          MESAJ          -> kişi bağlıysa ilet + ONAY; taşındıysa yeni kartına yönlendir;
                            değilse sakla + SAKLANDI
          ONAY/SAKLANDI  -> gönderen kişi bağlıysa telefona yaz; taşındıysa yönlendir; değilse sakla
          TAŞINDI        -> kişiyi yeni kartına yönlendirilecekler listesine yaz, sakladıklarını aktar
     3. Değilse aracıyım: atlama sınırı dolduysa at; taşkın paketiyse aktar;
        coğrafi paketse sadece hedefe yaklaşıyorsam aktar
*/

// ---------- Kütüphaneler ----------
#include <stdio.h>
#include <stdlib.h>
#include <ctype.h>
#include <inttypes.h>
#include <string.h>
#include <stdbool.h>
#include <stddef.h>
#include <math.h>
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
#include "nvs.h"
#include "psa/crypto.h"                     // SHA-256 (yönetici şifresi)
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

// Eski TEST_IGNORE_DIRECT kuralının yerini "sanal menzil" aldı (SETRANGE, NVS'te saklanır):
// kartlara konum verilip menzil girilince masada da çok atlamalı ağ kurulabiliyor.

#define GEO_MARGIN_M     10.0f           // "yaklaşıyorum" demek için en az bu kadar metre ilerleme
// İlk yayında aday alanı (CBF / BLR "birbirini duyan adaylar" fikri):
//   Hedefe yaklaşan her kart aday olursa, birbirini duymayan iki aday ikisi birden aktarır ve
//   bu her atlamada katlanır. Simülasyonda (tools/meshsim) 60 kartlık ağda mesaj başına yayın
//   ideal sayının ~3,7 katıydı. Çözüm: ilk yayında yalnız şu daire aday:
//     yayan karttan hedef yönüne R/2 ilerideki nokta merkezli, R/2 yarıçaplı daire (R = menzil).
//   Çapı R olan dairenin içindeki iki kart arası en fazla R: adaylar birbirini DUYAR, en iyisi
//   konuşunca ötekiler susar. Daire boşsa (yayan kart aktarma duymaz) yeniden yayında
//   (TEKRAR) alan kalkar, yaklaşan her kart aday olur.
//   R bilinmiyorsa (henüz yeterince paket duyulmadı) ±30° dilim kullanılır: 60°'lik dilimin
//   çapı da yarıçapı kadardır, R gerekmez ama alanı daha küçüktür.
#define GEO_SECTOR_COS   0.866f          // cos(30°)
// Bacak (leg) baytının düşük yarısındaki 8 biti: "boşluktan kurtarma taşkını" kopyası
#define LEG_RECOVERY     0x08
// Komşu listesi: son duyduğum yayanların konumu (her paket yayanın konumunu zaten taşıyor).
// Rota DEĞİL, sadece "çevremde kim var": menzil tahmini ve dairede aday var mı kararı için.
#define NEIGH_SIZE       24
#define NEIGH_TTL_US     (15LL * 60 * 1000000)    // 15 dk duyulmayan komşu unutulur
#define RANGE_MIN_SAMPLES 3              // bundan az komşuyla menzil tahmini yapılmaz (dilim kullanılır)
#define BINDING_SIZE     16              // taşınan kişi kaydı (bu karttan ayrılıp başka karta geçenler)
#define BINDING_TTL_US   (7LL * 24 * 3600 * 1000000)   // 7 gün sonra kayıt unutulur (kalıcı bellekte durur)
#define DELIVERED_SIZE   64              // teslim ettiğim son mesajlar (aynı mesaj iki yoldan gelirse)
#define INBOX_SIZE       32              // kartın saklayabildiği bekleyen mesaj/bildirim sayısı
#define TXQ_SIZE         32              // gönderim sırasındaki en fazla paket (yoğun aracılar için)
#define PENDING_SIZE     16              // cevap beklenen kendi mesajlarım
#define HOPWAIT_SIZE     16              // örtük onay beklenen yayınlarım
#define NICK_MAX         12              // takma ad en fazla 12 karakter (pakete sığsın)

// ---- Atlama sınırları ----
// Coğrafi paket her atlamada hedefe yaklaşmak zorunda, döngü yapamaz: sınır geniş tutulabilir.
// Şehir içinde bir atlama ~0,5–2 km ilerler; 15 km'lik bir şehri 32 atlama rahat geçer.
#define GEO_MAX_HOPS        32
// Şeritli taşkın (kaynak ve hedef konumu belli) coğrafi olarak sınırlı: geniş sınır.
#define CORRIDOR_MAX_HOPS   32
// Konumsuz taşkın her yere yayılır: atlama sınırı onu kısıtlayan tek şey.
#define FLOOD_MAX_HOPS      6
// Yönlendirilmiş paketin taşkını (şerit uygulanamaz, bkz. relay_packet): konumlar belli ama
// yol yönlendiren karttan başlıyor. Şehrin yarısını geçecek kadar.
#define FORWARD_FLOOD_MAX_HOPS 12
// Şerit: |ben-kaynak| + |ben-hedef| <= D + max(CORRIDOR_PAD_M, D/4)   (D = kaynak-hedef mesafesi)
#define CORRIDOR_PAD_M      1500.0f
// Taşkında aynı kopyayı bu kadar kez başkasından duyan kart kendi aktarmasını iptal eder
// (2 seyrek bölgelerde taşkını söndürüyordu; yayın fırtınası çalışmalarının önerdiği değer 3-4)
#define FLOOD_SUPPRESS_COUNT 3

// ---- Örtük onay (atlama başına güvenilirlik) ----
#define HOP_RETRIES         2            // duyulmayan yayını en fazla 2 kez daha yay
// Tekrarlar da duyulmadıysa ama hedefe benden yakın bir komşu biliyorsam sorun büyük ihtimalle
// çakışmadır (yoğun trafik), "boşluk" değil: taşkın başlatmadan önce bu kadar rastgele bekleyip
// bir kez daha yay. Simülasyonda yük altında taşkınlar trafiği katlayıp ağı kilitliyordu.
#define CONGEST_WAIT_MIN_MS 1500
#define CONGEST_WAIT_SPAN_MS 3000
// Sonraki kartın beklemesi (en çok ~760 ms) + yayın süresi + pay
#define HOP_ACK_WAIT_MS     (900 + 2 * LORA_MAX_AIRTIME_MS)

// ---- Uçtan uca bekleme (ACK/STORED gelmezse) ----
// Hedefe olan mesafeden tahmini atlama sayısı çıkarılır, gidiş+dönüş için süre verilir.
#define HOP_PROGRESS_M      400.0f       // bir atlamanın kötü durumda ilerlediği yol (şehir içi)
#define HOP_TIME_MS         1500         // bir atlamanın ortalama süresi (bekleme + yayın + kanal)
#define E2E_BASE_MS         6000
#define E2E_MAX_MS          180000

// ---- Kart kurulumu (yönetici) ----
// Konum, menzil ve yer adı sadece yönetici girişi yapmış telefonla değiştirilebilir.
#define ADMIN_MAX_FAILS     5            // bu kadar yanlış denemeden sonra kilitlen
#define ADMIN_LOCK_US       (5LL * 60 * 1000000)   // kilit süresi: 5 dakika
#define RESET_BUTTON_GPIO   0            // BOOT düğmesi: 5 sn basılı tutunca şifre sıfırlanır
#define RESET_HOLD_US       (5LL * 1000000)
#define LABEL_MAX           24           // kartın yer adı ("Sanayi Camii onu")

// ---- Coğrafi rehber (ad -> kişinin kartı) ----
// Ad, şehir sınırları içinde sabit bir noktaya çevrilir (özet / hash). Kayıt ve arama o noktaya
// coğrafi yoldan gider; noktaya en yakın kart rehber görevi görür. BÜTÜN KARTLARDA AYNI OLMALI.
// Malatya şehir merkezini kapsayan dikdörtgen (mikro-derece):
#define DIR_LAT_MIN         38300000
#define DIR_LAT_MAX         38420000
#define DIR_LON_MIN         38200000
#define DIR_LON_MAX         38420000
#define DIR_REPLICAS        2            // her kayıt iki farklı noktaya yazılır (rehber kartı kapanırsa)
#define DIR_SIZE            64           // bir kartın tutabildiği rehber kaydı
#define DIR_TTL_US          (7LL * 24 * 3600 * 1000000)   // kayıt 7 gün geçerli
#define DIR_MAX_RESULTS     3            // bir sonuç paketine sığan kişi sayısı
#define DIR_COARSE_UDEG     10000        // aramada konum 0,01°'ye (~1 km) yuvarlanır: tam yer verilmez
#define DIR_HOP_RETRIES     1            // nokta paketinde sonraki kart duyulmazsa "rehber benim"
// Rehber kartı ancak noktaya bu kadar yakınsa olunur: max(DIR_HOME_MIN_M, 1,5 × tahmini menzil).
// Noktaya menzilimden uzaksam arada mutlaka benden yakın kart vardır (yoksa o bölge boştur);
// yayınımın duyulmaması "rehber benim" demek değildir.
#define DIR_HOME_MIN_M      2000.0f
#define NEIGH_WARM_MIN      4               // bundan az komşu biliyorsam tablom "soğuk": boşluk sayma

// ---- Görev döngüsü (duty cycle) ----
// 433 MHz kısa menzilli cihaz bandında genelde %10 (ETSI EN 300 220). Türkiye'deki kesin
// değer BTK düzenlemesinden kontrol edilmeli. Kova: saniyede DUTY_PERCENT*10 ms yayın hakkı birikir.
#define DUTY_PERCENT        10
#define DUTY_BUCKET_MS      60000        // en fazla 60 sn'lik hak biriktirilir (ani yük için)
#define DUTY_SHED_PERCENT   25           // hak bunun altına düşünce taşkın aktarmaları bırakılır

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
#define MODE_CAD            0x87        // kanal etkinliği algılama (bir kez ölç)

// RegIrqFlags bitleri
#define IRQ_CAD_DETECTED       0x01     // CAD: kanalda LoRa sinyali var
#define IRQ_CAD_DONE           0x04     // CAD bitti
#define IRQ_TX_DONE            0x08     // gönderim bitti
#define IRQ_PAYLOAD_CRC_ERROR  0x20     // paket bozuk geldi
#define IRQ_RX_DONE            0x40     // paket geldi

// RegModemStat bitleri: 0 = sinyal algılandı, 1 = sinyale kilitlendi, 3 = başlık alındı
#define MODEM_STAT_BUSY        0x0B

#define SX1278_VERSION   0x12           // RegVersion'ın beklenen değeri
#define RSSI_OFFSET_LF   (-164)         // 433 MHz (düşük frekans portu) için veri sayfasındaki sabit

// ---- Modem ayarları (bütün kartlarda AYNI olmalı) ----
// SF8 / BW125 / CR4/5: SF9'a göre ~3 dB daha az menzil, ama paketler havada ~%45 daha kısa.
// Yoğun ağda kanal daha az dolar, aynı anda şehrin farklı yerlerinde konuşulabilir.
#define LORA_SF          8
#define LORA_BW_HZ       125000
#define LORA_CR          1              // 4/5
#define LORA_PREAMBLE    8
#define LORA_MAX_AIRTIME_MS  360        // en uzun paket (118 bayt) SF8'de ~349 ms

static spi_device_handle_t s_lora_spi;

// ---------- Mesh paket yapısı ----------

#define PROTO_VERSION      3             // paketin ilk baytı: eski sürüm paketleri ve gürültü elenir

#define MSG_TYPE_MESSAGE   1             // mesaj
#define MSG_TYPE_ACK       2             // alıcının telefonuna ulaştı
#define MSG_TYPE_STORED    3             // alıcının kartına ulaştı ama kişi bağlı değil, saklandı
#define MSG_TYPE_MOVED     4             // "bu kişi artık bana bağlı" (yeni kart -> eski kart)
#define MSG_TYPE_MOVED_ACK 5             // eski kart: "tamam, kaydettim" (eski kart -> yeni kart)
#define MSG_TYPE_HOPACK    6             // kısa atlama onayı: "paketini aldım" (aktarılmaz)
// Rehber paketleri. "Nokta paketi": dest_id hepsi 0, dest_lat/lon = adın rehber noktası.
#define MSG_TYPE_DIR_REG    7            // rehbere kayıt (text[0]='A') ya da silme ('D')
#define MSG_TYPE_DIR_QUERY  8            // rehberde ad arama
#define MSG_TYPE_DIR_RESULT 9            // arama sonucu (rehber kartı -> arayan kart), text ikili
#define MSG_TYPE_INTRO      10           // tanışma isteği (arayan -> rehber noktası -> kişinin kartı)

#define FLAG_FLOOD         0x01          // taşkın: herkes aktarır (konum yok ya da yedek deneme)
#define FLAG_FORWARDED     0x02          // eski kart, taşınan kişi için yeni karta yönlendirdi
#define FLAG_RETX          0x04          // atlama düzeyinde yeniden yayın (örtük onay duyulmadı)
#define FLAG_LOCAL         0x08          // tek atlamalık yerel kopya (aktarılmaz): rehber kaydını
                                         // noktanın çevresindeki kartlara da yazmak için
#define LEG_LOCAL          0x80          // yerel kopyanın bacağı: aslıyla karışmasın (kopya kontrolü)

// Konum: mikro-derece (derece × 1.000.000) tam sayı. 1 mikro-derece ≈ 11 cm.
#define LOC_UNKNOWN        INT32_MIN

// Bayt numaraları 0'dan sayılır.
typedef struct __attribute__((packed)) {
    uint8_t  ver;                    // bayt 0      : PROTO_VERSION
    uint8_t  type;                   // bayt 1      : 1 mesaj, 2 onay, 3 saklandı, 4 taşındı
    uint8_t  flags;                  // bayt 2      : FLAG_FLOOD / FLAG_FORWARDED
    uint8_t  leg;                    // bayt 3      : yeniden deneme (alt 4 bit) / yönlendirme (üst 4 bit)
    uint16_t msg_id;                 // bayt 4–5    : gönderen kartın mesaj numarası (onayda aynı kalır)
    uint8_t  source_id[ID_LEN];      // bayt 6–11   : paketi oluşturan KART
    uint8_t  dest_id[ID_LEN];        // bayt 12–17  : paketin gittiği KART
    uint32_t src_user;               // bayt 18–21  : gönderen KİŞİ
    uint32_t dest_user;              // bayt 22–25  : alıcı KİŞİ
    uint8_t  hop_count;              // bayt 26     : paket kaç kez aktarıldı (gönderende 0)
    uint8_t  relay_id[ID_LEN];       // bayt 27–32  : paketi ŞU AN YAYAN kart (her yayında yazılır)
    int32_t  src_lat, src_lon;       // bayt 33–40  : kaynak kartın konumu (ACK'te: teslim eden kart)
    int32_t  dest_lat, dest_lon;     // bayt 41–48  : hedef kartın konumu (yönlendirmenin pusulası)
    int32_t  tx_lat, tx_lon;         // bayt 49–56  : paketi şu an YAYAN kartın konumu (her yayında yazılır)
    char     name[NICK_MAX + 1];     // bayt 57–69  : gönderen kişinin takma adı
    char     text[48];               // bayt 70–117 : mesaj (onayda boş) — sadece dolu kısmı yayılır
} mesh_packet_t;                     // en fazla 118 bayt; boş metinli onay 71 bayt

// Değişken boy: metnin sadece dolu kısmı ve sonundaki '\0' havaya çıkar.
// Eskiden her paket (onaylar dahil) 91 bayt gidiyordu; şimdi onaylar 71 bayt, kısa mesajlar da kısa.
#define PACKET_MIN_LEN  ((int)offsetof(mesh_packet_t, text) + 1)

static int packet_wire_len(const mesh_packet_t *p)
{
    if (p->type == MSG_TYPE_DIR_RESULT) {
        return (int)sizeof(mesh_packet_t);      // ikili sonuç listesi: içinde 0 baytı olabilir
    }
    return (int)offsetof(mesh_packet_t, text) + (int)strnlen(p->text, sizeof(p->text) - 1) + 1;
}

// Arama sonucundaki bir kişi (text alanına en fazla 3 tane sığar: 1 + 3 × 14 = 43 bayt)
typedef struct __attribute__((packed)) {
    uint32_t user;
    int32_t  lat, lon;               // ~1 km'ye yuvarlanmış konum (tam yer verilmez)
    uint16_t age_h;                  // kaç saat önce kaydoldu
} dir_hit_t;

// Kısa atlama onayı: 26 bayt (SF8'de ~123 ms). Tam paket 71+ bayt (~236 ms) olurdu.
// Gönderim sırasında mesh_packet_t içinde taşınır: source_id/msg_id/leg = onaylanan paket,
// dest_id = onayı bekleyen (paketi bana yayan) kart, hop_count = onaylanan paketin türü.
typedef struct __attribute__((packed)) {
    uint8_t  ver;
    uint8_t  type;                   // MSG_TYPE_HOPACK
    uint8_t  acked_type;             // onaylanan paketin türü
    uint8_t  leg;
    uint16_t msg_id;
    uint8_t  source_id[ID_LEN];      // onaylanan paketi oluşturan kart
    uint8_t  to_id[ID_LEN];          // onayı bekleyen kart
    int32_t  tx_lat, tx_lon;         // onayı yayan kart (sanal menzil için)
} hop_ack_t;

// ---------- Bu kartın durumu ----------

static uint8_t  s_my_id[ID_LEN];     // kartın MAC'i
static char     s_my_name[16];       // ekranda kısa ad (ör. "ESP-82C0")
static char     s_full_id[24];       // ekranda tam MAC
static uint16_t s_next_msg_id;       // bir sonraki paketin numarası (açılışta rastgele başlar)
static int32_t  s_my_lat = LOC_UNKNOWN;   // bu kartın konumu (NVS'ten, SETLOC ile yazılır)
static int32_t  s_my_lon = LOC_UNKNOWN;
static uint32_t s_range_m = 0;       // sanal menzil (metre), 0 = kapalı

// ---- Kart kurulumu ----
// Şifrenin kendisi değil, özeti saklanır: pw_hash = SHA-256(tuz || şifre).
// Giriş: kart her seferinde yeni bir rastgele sayı (nonce) verir, telefon
// SHA-256(nonce || pw_hash) yollar. Şifre Bluetooth'tan hiç düz yazı olarak gitmez,
// yakalanan bir cevap bir daha kullanılamaz.
static bool     s_claimed = false;   // kurulum yapıldı mı (şifre var mı)
static uint8_t  s_pw_salt[16];
static uint8_t  s_pw_hash[32];
static uint32_t s_setup_code = 0;    // kurulmamış kartın ekranındaki 6 haneli kod (her açılışta yeni)
static int      s_admin_fails = 0;
static int64_t  s_admin_lock_until_us = 0;
static char     s_label[LABEL_MAX + 1] = "";   // kartın yer adı

// ---- Bu karta bağlı telefonlar (kişiler) ----
typedef struct {
    bool     used;                   // bu yer dolu mu
    uint16_t conn;                   // BLE bağlantı numarası
    bool     notify;                 // telefon bildirimleri açtı mı (açmadıysa ona yazamayız)
    bool     hello;                  // HELLO ile kendini tanıttı mı
    bool     admin;                  // yönetici girişi yaptı mı (bağlantı kopunca biter)
    bool     nonce_valid;
    uint8_t  nonce[16];              // son CHAL'da verilen tek kullanımlık sayı
    int64_t  last_dir_us;            // son rehber araması (sık aramayı sınırlamak için)
    uint32_t user;                   // kullanıcı kimliği (4 bayt)
    char     name[NICK_MAX + 1];     // takma ad
    char     line[160];              // telefondan gelen satırı biriktirme tamponu
    int      line_len;
} phone_t;
static phone_t s_phones[MAX_PHONES];

// ---- Onay beklenen mesajlar (gönderen kartta) ----
typedef struct {
    bool          used;
    uint16_t      msg_id;
    uint32_t      user;              // mesajı gönderen kişi (sonuç ona bildirilecek)
    int64_t       deadline_us;
    bool          flood_retried;     // taşkınla yeniden denendi mi
    mesh_packet_t p;                 // yeniden denemek için mesajın (ya da MOVED'in) kopyası
} pending_t;
static pending_t s_pending[PENDING_SIZE];

// ---- Örtük onay beklenen yayınlarım (atlama başına) ----
// Coğrafi bir paketi yaydıktan sonra, sonraki kartın aynı paketi yaydığını (ya da hedefin
// cevabını / HOPACK'i) duymayı beklerim. Duymazsam paketi yeniden yayarım.
typedef struct {
    bool          used;
    int64_t       deadline_us;
    uint8_t       retries_left;
    bool          congest_retry;     // "çakışma olabilir" diye uzun beklemeli ek deneme yapıldı mı
    mesh_packet_t p;                 // yaydığım kopya (hop_count = benim yaydığım)
} hopwait_t;
static hopwait_t s_hopwait[HOPWAIT_SIZE];

// ---- Görev döngüsü kovası ----
static int64_t s_duty_tokens_us = (int64_t)DUTY_BUCKET_MS * 1000;   // başta dolu
static int64_t s_duty_last_us   = 0;
static int64_t s_tx_total_us    = 0;     // açılıştan beri toplam yayın süresi (ekran / ölçüm)
static uint32_t s_tx_count      = 0;     // açılıştan beri yayın sayısı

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
    uint8_t       heard;             // beklerken aynı kopyayı kaç kez başkasından duydum (taşkın)
    uint8_t       backoff;           // kanal dolu yüzünden kaç kez ertelendi
    mesh_packet_t p;
} txq_t;
static txq_t    s_txq[TXQ_SIZE];
static uint32_t s_txq_order = 0;

// ---- Taşınan kişiler: bu karttan ayrılıp başka bir karta bağlananlar ----
// Sadece BU KARTA bir zamanlar bağlanmış kişiler tutulur; başka kartların konumu tutulmaz.
typedef struct {
    bool     used;
    uint32_t user;
    uint8_t  card[ID_LEN];           // kişinin yeni kartı
    int32_t  lat, lon;               // yeni kartın konumu
    int64_t  since_us;
} binding_t;
static binding_t s_bindings[BINDING_SIZE];

// Saklama kutusu ve taşınma kayıtları kalıcı belleğe (NVS) de yazılır: kart kapanıp açılınca
// (pil bitti, elektrik gitti) bekleyen mesajlar ve "kişi şuraya taşındı" bilgisi kaybolmasın.
// Eskiden ikisi de RAM'deydi: gönderen gri ✓✓ görüyor ama mesaj kart kapanınca yok oluyordu.
// Flash yıpranmasın diye değişiklikler en fazla 30 sn'de bir yazılır.
#define STORE_SAVE_US    (30LL * 1000000)
static bool    s_store_dirty    = false;
static int64_t s_store_saved_us = 0;

// ---- Teslim ettiğim son mesajlar ----
// Aynı mesaj hem coğrafi yoldan hem taşkın yedeğinden gelebilir: ikinci kez telefona
// verme, sadece cevabı tekrar yolla (ilk cevap kaybolmuş olabilir).
typedef struct {
    uint8_t  source_id[ID_LEN];
    uint16_t msg_id;
    uint8_t  result;                 // MSG_TYPE_ACK / MSG_TYPE_STORED / 0 = yönlendirildi
    bool     used;
    char     who[NICK_MAX + 1];      // ACK'te yollanan ad
} delivered_t;
static delivered_t s_delivered[DELIVERED_SIZE];
static int s_delivered_next = 0;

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
// KONUM: mikro-derece tam sayılarla çalışan küçük yardımcılar
// =====================================================================

static bool loc_known(int32_t lat, int32_t lon)
{
    return lat != LOC_UNKNOWN && lon != LOC_UNKNOWN;
}

static bool my_loc_known(void)
{
    return loc_known(s_my_lat, s_my_lon);
}

// İki konum arası yaklaşık mesafe (metre). Kartlar arası birkaç km için düz harita
// yaklaşımı (equirectangular) yeterince doğru ve hızlı.
static float dist_m(int32_t lat1, int32_t lon1, int32_t lat2, int32_t lon2)
{
    const float M_PER_UDEG = 0.11132f;                 // 1 mikro-derece enlem ≈ 0,111 m
    float mid_lat_rad = ((lat1 / 2 + lat2 / 2) / 1e6f) * (float)M_PI / 180.0f;
    float dy = (float)(lat2 - lat1) * M_PER_UDEG;
    float dx = (float)(lon2 - lon1) * M_PER_UDEG * cosf(mid_lat_rad);
    return sqrtf(dx * dx + dy * dy);
}

// ---- Komşu listesi (duyduğum yayanların konumu) ----
typedef struct {
    bool    used;
    int32_t lat, lon;
    int64_t seen_us;
} neigh_t;
static neigh_t s_neigh[NEIGH_SIZE];

static void neigh_heard(int32_t tx_lat, int32_t tx_lon)
{
    if (!loc_known(s_my_lat, s_my_lon) || !loc_known(tx_lat, tx_lon)) return;
    if (tx_lat == s_my_lat && tx_lon == s_my_lon) return;
    int64_t now = esp_timer_get_time();
    int slot = -1;
    for (int i = 0; i < NEIGH_SIZE; i++) {
        neigh_t *n = &s_neigh[i];
        if (n->used && n->lat == tx_lat && n->lon == tx_lon) {
            n->seen_us = now;                       // aynı kart (konumu aynı)
            return;
        }
        if (slot < 0 && (!n->used || now - n->seen_us > NEIGH_TTL_US)) slot = i;
    }
    if (slot < 0) {                                 // dolu: en eskisinin yerine
        slot = 0;
        for (int i = 1; i < NEIGH_SIZE; i++) if (s_neigh[i].seen_us < s_neigh[slot].seen_us) slot = i;
    }
    s_neigh[slot] = (neigh_t){ .used = true, .lat = tx_lat, .lon = tx_lon, .seen_us = now };
}

static bool neigh_fresh(const neigh_t *n)
{
    return n->used && esp_timer_get_time() - n->seen_us <= NEIGH_TTL_US;
}

// Tahmini menzil (m), bilinmiyorsa 0: duyduğum en uzak komşu. Sanal menzil açıksa o kullanılır.
static float range_estimate(void)
{
    if (s_range_m > 0) return (float)s_range_m;
    int n = 0;
    float m = 0;
    for (int i = 0; i < NEIGH_SIZE; i++) {
        if (!neigh_fresh(&s_neigh[i])) continue;
        float d = dist_m(s_my_lat, s_my_lon, s_neigh[i].lat, s_neigh[i].lon);
        if (d > m) m = d;
        n++;
    }
    return n >= RANGE_MIN_SAMPLES ? m : 0;
}

// (lat,lon) noktası, (tx) konumundaki kartın (dest) yönündeki ilk-yayın aday alanında mı?
// Alan: R biliniyorsa tx'ten hedef yönünde R/2 ilerideki nokta merkezli R/2 yarıçaplı daire,
// bilinmiyorsa ±30° dilim. İkisinde de alanın içindeki iki kart birbirini duyar.
static bool in_area(int32_t tx_lat, int32_t tx_lon, int32_t dest_lat, int32_t dest_lon,
                    int32_t lat, int32_t lon, float r)
{
    const float M_PER_UDEG = 0.11132f;
    float c  = cosf(((tx_lat / 2 + lat / 2) / 1e6f) * (float)M_PI / 180.0f);
    float ax = (float)(lon - tx_lon) * M_PER_UDEG * c;
    float ay = (float)(lat - tx_lat) * M_PER_UDEG;
    float bx = (float)(dest_lon - tx_lon) * M_PER_UDEG * c;
    float by = (float)(dest_lat - tx_lat) * M_PER_UDEG;
    float la = sqrtf(ax * ax + ay * ay), lb = sqrtf(bx * bx + by * by);
    if (la < 1.0f || lb < 1.0f) return true;
    if (r > 0) {
        // Daire: merkez = yayan + (R/2) * (hedef yönü), yarıçap R/2
        float mx = bx / lb * r / 2, my = by / lb * r / 2;
        float dx = ax - mx, dy = ay - my;
        return dx * dx + dy * dy <= (r / 2) * (r / 2);
    }
    return ax * bx + ay * by >= GEO_SECTOR_COS * la * lb;
}

// Ben, bu paketi yayan kartın ilk-yayın aday alanında mıyım?
static bool in_sector(const mesh_packet_t *p)
{
    return in_area(p->tx_lat, p->tx_lon, p->dest_lat, p->dest_lon, s_my_lat, s_my_lon, range_estimate());
}

// Komşu listemde hedefe benden (en az GEO_MARGIN_M) yakın, yakın zamanda duyduğum bir kart var mı?
// Yoksa gerçekten "boşluk"tayım; varsa yayınım büyük ihtimalle çakışmada kayboldu.
static bool progress_neighbor_known(const mesh_packet_t *p)
{
    if (!my_loc_known() || !loc_known(p->dest_lat, p->dest_lon)) return false;
    float d_me = dist_m(s_my_lat, s_my_lon, p->dest_lat, p->dest_lon);
    for (int i = 0; i < NEIGH_SIZE; i++) {
        if (!neigh_fresh(&s_neigh[i])) continue;
        if (dist_m(s_neigh[i].lat, s_neigh[i].lon, p->dest_lat, p->dest_lon) + GEO_MARGIN_M < d_me) return true;
    }
    return false;
}


// Konumu telefona yazmak için "41.015137" biçimine çevirir; bilinmiyorsa "-"
static void udeg_to_str(int32_t v, char *out, int out_size)
{
    if (v == LOC_UNKNOWN) {
        snprintf(out, out_size, "-");
        return;
    }
    int64_t a = v < 0 ? -(int64_t)v : v;
    snprintf(out, out_size, "%s%" PRId64 ".%06" PRId64, v < 0 ? "-" : "", a / 1000000, a % 1000000);
}

// "41.015137" ya da "-" metnini mikro-dereceye çevirir. Hatalıysa false.
// is_lat: enlem ±90, boylam ±180 aralığında olmalı.
static bool str_to_udeg(const char *s, bool is_lat, int32_t *out)
{
    if (s[0] == '-' && (s[1] == '\0' || s[1] == ' ')) {
        *out = LOC_UNKNOWN;
        return true;
    }
    char *end;
    double d = strtod(s, &end);
    if (end == s || (*end != '\0' && *end != ' ')) {
        return false;
    }
    if (is_lat ? (d < -90.0 || d > 90.0) : (d < -180.0 || d > 180.0)) {
        return false;
    }
    *out = (int32_t)llround(d * 1e6);
    return true;
}

// "boşluk + sonraki kelime"ye atlar
static const char *next_token(const char *s)
{
    while (*s != '\0' && *s != ' ') s++;
    while (*s == ' ') s++;
    return s;
}

// =====================================================================
// KALICI AYARLAR (NVS): kartın konumu ve sanal menzil
// =====================================================================

static void settings_load(void)
{
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READONLY, &h) != ESP_OK) {
        return;                                     // hiç kaydedilmemiş: konum yok, menzil kapalı
    }
    int32_t lat, lon;
    if (nvs_get_i32(h, "lat", &lat) == ESP_OK && nvs_get_i32(h, "lon", &lon) == ESP_OK) {
        s_my_lat = lat;
        s_my_lon = lon;
    }
    uint32_t range;
    if (nvs_get_u32(h, "range", &range) == ESP_OK) {
        s_range_m = range;
    }
    size_t n1 = sizeof(s_pw_salt), n2 = sizeof(s_pw_hash), n3 = sizeof(s_label);
    if (nvs_get_blob(h, "pw_salt", s_pw_salt, &n1) == ESP_OK && n1 == sizeof(s_pw_salt) &&
        nvs_get_blob(h, "pw_hash", s_pw_hash, &n2) == ESP_OK && n2 == sizeof(s_pw_hash)) {
        s_claimed = true;
    }
    if (nvs_get_str(h, "label", s_label, &n3) != ESP_OK) {
        s_label[0] = '\0';
    }
    nvs_close(h);
}

static void settings_save(void)
{
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READWRITE, &h) != ESP_OK) {
        ESP_LOGE(TAG, "NVS acilamadi, ayar kaydedilmedi");
        return;
    }
    nvs_set_i32(h, "lat", s_my_lat);
    nvs_set_i32(h, "lon", s_my_lon);
    nvs_set_u32(h, "range", s_range_m);
    nvs_set_str(h, "label", s_label);
    if (s_claimed) {
        nvs_set_blob(h, "pw_salt", s_pw_salt, sizeof(s_pw_salt));
        nvs_set_blob(h, "pw_hash", s_pw_hash, sizeof(s_pw_hash));
    } else {
        nvs_erase_key(h, "pw_salt");                // sıfırlandı: şifre yok
        nvs_erase_key(h, "pw_hash");
    }
    nvs_commit(h);
    nvs_close(h);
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
    lora_write_reg(REG_MODEM_CONFIG_2, (LORA_SF << 4) | 0x04);   // SF8, CRC açık
    lora_write_reg(REG_MODEM_CONFIG_3, 0x04);       // otomatik kazanç (SF8'de düşük hız optimizasyonu gerekmez)

    lora_write_reg(REG_FIFO_TX_BASE_ADDR, 0x00);
    lora_write_reg(REG_FIFO_RX_BASE_ADDR, 0x00);

    lora_write_reg(REG_OP_MODE, MODE_STANDBY);
    ESP_LOGI(TAG, "Radio ready: 433.5 MHz, SF%d, BW125", LORA_SF);
}

// En uzun paket SF8/BW125'te havada ~0,35 sn kalır. Bu sürenin çok üstünde
// TX_DONE gelmezse radyo takılmış demektir: sonsuza kadar beklemek yerine vazgeç.
#define LORA_TX_TIMEOUT_MS  2000

// Paketin havada kalma süresi (Semtech AN1200.13 formülü), mikrosaniye.
// Açık başlık, CRC açık, düşük hız optimizasyonu kapalı.
static int64_t lora_airtime_us(int len)
{
    const int64_t tsym_us = ((int64_t)1 << LORA_SF) * 1000000LL / LORA_BW_HZ;
    int num = 8 * len - 4 * LORA_SF + 28 + 16;      // 16 = CRC, başlık açık (H=0)
    int den = 4 * LORA_SF;
    int ceil_v = num > 0 ? (num + den - 1) / den : 0;
    int payload_sym = 8 + ceil_v * (LORA_CR + 4);
    return (LORA_PREAMBLE * 4 + 17) * tsym_us / 4 + payload_sym * tsym_us;   // (n+4,25) sembol önsöz
}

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

// Dinle-sonra-konuş: kanalda LoRa yayını var mı?
// RegModemStat sadece alıcı bir önsözü yakalamışsa "dolu" der ve anlık bir okumadır.
// CAD ise ~2 sembol (SF8'de ~4 ms) boyunca kanalı özel olarak ölçer; Semtech'in bu iş için
// önerdiği yöntem budur. Ölçümden sonra tekrar dinlemeye dönülür.
static bool lora_channel_busy(void)
{
    if (lora_read_reg(REG_MODEM_STAT) & MODEM_STAT_BUSY) {
        return true;                                // zaten bir paket alıyoruz
    }
    if (lora_read_reg(REG_IRQ_FLAGS) & IRQ_RX_DONE) {
        return true;                                // okunmayı bekleyen paket var: önce o işlensin
    }
    lora_write_reg(REG_OP_MODE, MODE_STANDBY);
    lora_write_reg(REG_IRQ_FLAGS, 0xFF);
    lora_write_reg(REG_OP_MODE, MODE_CAD);
    int64_t deadline_us = esp_timer_get_time() + 50000;
    uint8_t flags = 0;
    while (((flags = lora_read_reg(REG_IRQ_FLAGS)) & IRQ_CAD_DONE) == 0) {
        if (esp_timer_get_time() > deadline_us) break;
    }
    lora_start_receive();                           // bayrakları temizler, dinlemeye döner
    return (flags & IRQ_CAD_DETECTED) != 0;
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
//   - Kural: kuyruğun dolma süresi > bir paketin ağdaki ömrü. Yoksa taşkının uzak
//     kollarından geç gelen kopya "yeni" sanılır ve yeniden yayılır (yayın fırtınası).
//   - Yoğun bir mahallede kart saniyede ~3 paket duyabilir (SF8, kısa paketler).
//   - Bir paketin ömrü: 32 atlama × ~1,5 sn ≈ 48 sn. Yedek taşkınla birlikte ~1 dk.
//   - 256 kayıt en erken ~85 sn'de dolar (256 / 3). 85 sn > 60 sn, güvenli.
//   - Bellek: 256 × 12 bayt ≈ 3 KB. ESP32'nin 520 KB RAM'i yanında küçük.

typedef struct {
    uint8_t  source_id[ID_LEN];      // paketi oluşturan kart (6 bayt)
    uint16_t msg_id;                 // mesaj numarası
    uint8_t  type;                   // tip: onay mesajla aynı numarayı taşıdığı için şart
    uint8_t  leg;                    // yeniden deneme / yönlendirme kopyası ayrı paket sayılır
    bool     handled;                // ben aktardım ya da hedef bendim: tekrar gelirse HOPACK verebilirim
    bool     suppressed;             // başkası benden önce aktardı: yeniden yayında da aday olmam
    uint8_t  my_hop;                 // aktardığım kopyanın atlama sayısı (hedefsem 255)
    uint16_t best_d10;               // duyduğum kopyaları yayanların hedefe en yakını (10 m birim)
} seen_entry_t;

#define SEEN_SIZE 256
static seen_entry_t s_seen[SEEN_SIZE];
static int s_seen_next = 0;          // bir sonraki kaydın yazılacağı yer
static int s_seen_count = 0;         // kuyrukta kaç kayıt var

static seen_entry_t *seen_find(const mesh_packet_t *p)
{
    for (int i = 0; i < s_seen_count; i++) {
        seen_entry_t *e = &s_seen[i];
        if (e->msg_id == p->msg_id && e->type == p->type && e->leg == p->leg &&
            id_equal(e->source_id, p->source_id)) {
            return e;
        }
    }
    return NULL;
}

// Daha önce gördüysem true döner. Görmediysem kuyruğa ekler ve false döner.
static bool seen_before(const mesh_packet_t *p)
{
    if (seen_find(p) != NULL) {
        return true;
    }
    seen_entry_t *e = &s_seen[s_seen_next];
    id_copy(e->source_id, p->source_id);
    e->msg_id  = p->msg_id;
    e->type    = p->type;
    e->leg     = p->leg;
    e->handled = false;
    e->suppressed = false;
    e->my_hop = 0;
    e->best_d10 = 0xFFFF;
    s_seen_next = (s_seen_next + 1) % SEEN_SIZE;   // 255'ten sonra 0'a dön
    if (s_seen_count < SEEN_SIZE) {
        s_seen_count++;
    }
    return false;
}

// Bu kopyayı yayan kartın hedefe uzaklığı (10 m birim, bilinmiyorsa 0xFFFF)
static uint16_t tx_dest_d10(const mesh_packet_t *p, int32_t tx_lat, int32_t tx_lon)
{
    if (!loc_known(tx_lat, tx_lon) || !loc_known(p->dest_lat, p->dest_lon)) return 0xFFFF;
    float d = dist_m(tx_lat, tx_lon, p->dest_lat, p->dest_lon) / 10.0f;
    return d > 65000.0f ? 65000 : (uint16_t)d;
}
static void seen_note_copy(const mesh_packet_t *p, int32_t tx_lat, int32_t tx_lon)
{
    seen_entry_t *e = seen_find(p);
    uint16_t d = tx_dest_d10(p, tx_lat, tx_lon);
    if (e != NULL && d < e->best_d10) e->best_d10 = d;
}
static void seen_mark_relayed(const mesh_packet_t *p, uint8_t my_hop)
{
    seen_entry_t *e = seen_find(p);
    if (e != NULL) {
        e->handled = true;
        e->my_hop = my_hop;
    }
}
static void seen_mark_suppressed(const mesh_packet_t *p)
{
    seen_entry_t *e = seen_find(p);
    if (e != NULL) {
        e->handled = false;
        e->suppressed = true;
    }
}

static const char *type_name(uint8_t type)
{
    if (type == MSG_TYPE_ACK)    return "ONAY";
    if (type == MSG_TYPE_STORED) return "SAKLANDI";
    if (type == MSG_TYPE_MOVED)  return "TASINDI";
    if (type == MSG_TYPE_MOVED_ACK) return "TASINMA-ONAY";
    if (type == MSG_TYPE_HOPACK) return "ATLAMA-ONAY";
    if (type == MSG_TYPE_DIR_REG) return "REHBER-KAYIT";
    if (type == MSG_TYPE_DIR_QUERY) return "REHBER-ARAMA";
    if (type == MSG_TYPE_DIR_RESULT) return "REHBER-SONUC";
    if (type == MSG_TYPE_INTRO) return "TANISMA";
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

static bool is_geo(const mesh_packet_t *p)
{
    return !(p->flags & (FLAG_FLOOD | FLAG_LOCAL)) && loc_known(p->dest_lat, p->dest_lon);
}

// Rehber noktasına giden paket mi? (hedef kart yok, hedef bir konum)
static bool is_point_packet(const mesh_packet_t *p)
{
    return id_is_zero(p->dest_id) &&
           (p->type == MSG_TYPE_DIR_REG || p->type == MSG_TYPE_DIR_QUERY || p->type == MSG_TYPE_INTRO);
}

static int duty_percent_left(void);

// Paketi sıraya koyar. delay_ms kadar sonra gönderilmeye hazır olur. Sıra doluysa false.
static bool txq_push(const mesh_packet_t *p, int delay_ms)
{
    for (int i = 0; i < TXQ_SIZE; i++) {
        if (!s_txq[i].used) {
            s_txq[i] = (txq_t){
                .used          = true,
                .p             = *p,
                .not_before_us = esp_timer_get_time() + delay_ms * 1000LL,
                .order         = s_txq_order++,
            };
            return true;
        }
    }
    ESP_LOGW(TAG, "Gonderim sirasi dolu, %s #%04X atildi", type_name(p->type), p->msg_id);
    return false;
}

// Sırada aynı paketin (kart, no, tür, bacak) bekleyen kopyası varsa onu bulur
static txq_t *txq_find_same(const mesh_packet_t *p)
{
    for (int i = 0; i < TXQ_SIZE; i++) {
        txq_t *q = &s_txq[i];
        if (q->used && q->p.type != MSG_TYPE_HOPACK && id_equal(q->p.source_id, p->source_id) &&
            q->p.msg_id == p->msg_id && q->p.type == p->type && q->p.leg == p->leg) {
            return q;
        }
    }
    return NULL;
}

// ---- Görev döngüsü kovası ----
static void duty_refill(void)
{
    int64_t now = esp_timer_get_time();
    if (s_duty_last_us == 0) s_duty_last_us = now;
    s_duty_tokens_us += (now - s_duty_last_us) * DUTY_PERCENT / 100;
    if (s_duty_tokens_us > (int64_t)DUTY_BUCKET_MS * 1000) s_duty_tokens_us = (int64_t)DUTY_BUCKET_MS * 1000;
    s_duty_last_us = now;
}

static int duty_percent_left(void)
{
    duty_refill();
    return (int)(s_duty_tokens_us * 100 / ((int64_t)DUTY_BUCKET_MS * 1000));
}

// ---- Örtük onay: yaydığım coğrafi paketi takibe al ----
static void hopwait_add(const mesh_packet_t *p)
{
    int slot = -1;
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (w->used && w->p.msg_id == p->msg_id && w->p.type == p->type && w->p.leg == p->leg &&
            id_equal(w->p.source_id, p->source_id)) {
            slot = i;                               // yeniden yayın: aynı kaydı tazele
            break;
        }
        if (!w->used && slot < 0) slot = i;
    }
    if (slot < 0) {
        ESP_LOGW(TAG, "Ortuk onay tablosu dolu: #%04X takip edilmiyor", p->msg_id);
        return;
    }
    hopwait_t *w = &s_hopwait[slot];
    bool fresh = !w->used || w->p.msg_id != p->msg_id;
    w->used = true;
    w->p = *p;
    w->p.flags &= ~FLAG_RETX;
    // Nokta paketinde "sonraki kart yok" = rehber kartı benim: o yüzden daha az tekrar
    if (fresh) {
        w->retries_left  = is_point_packet(p) ? DIR_HOP_RETRIES : HOP_RETRIES;
        w->congest_retry = false;
    }
    w->deadline_us = esp_timer_get_time() + (HOP_ACK_WAIT_MS + esp_random() % 200) * 1000LL;
}

// Paketi havaya çıkarır: önce kendi kuyruğuma ekle (geri dönerse tanıyayım), sonra yay, sonra dinle
static void mesh_send_now(mesh_packet_t *p)
{
    uint8_t wire[sizeof(mesh_packet_t)];
    int len;
    p->ver = PROTO_VERSION;

    if (p->type == MSG_TYPE_HOPACK) {
        hop_ack_t a = {
            .ver = PROTO_VERSION, .type = MSG_TYPE_HOPACK, .acked_type = p->hop_count,
            .leg = p->leg, .msg_id = p->msg_id, .tx_lat = s_my_lat, .tx_lon = s_my_lon,
        };
        id_copy(a.source_id, p->source_id);
        id_copy(a.to_id, p->dest_id);
        memcpy(wire, &a, sizeof(a));
        len = sizeof(a);
    } else {
        seen_before(p);                             // sonucu önemli değil, amaç kuyruğa eklemek
        p->tx_lat = s_my_lat;                       // dinleyenler "yayan nerede?" diye buna bakar
        p->tx_lon = s_my_lon;
        seen_note_copy(p, s_my_lat, s_my_lon);

        id_copy(p->relay_id, s_my_id);              // yayan benim (örtük onay ve HOPACK buna göre)
        len = packet_wire_len(p);                   // metnin boş kısmı havaya çıkmaz
        memcpy(wire, p, len);
    }

    int64_t start_us = esp_timer_get_time();
    bool ok = lora_send(wire, len);
    int64_t air_us = esp_timer_get_time() - start_us;
    lora_start_receive();                           // her durumda dinlemeye dön
    duty_refill();
    s_duty_tokens_us -= air_us;                     // ölçülen gerçek yayın süresi düşülür
    s_tx_total_us += air_us;
    s_tx_count++;
    if (!ok) {
        // Gönderen kartta bekleyen mesajsa ACK gelmeyecek: süre dolunca yeniden denenir / TIMEOUT.
        ESP_LOGE(TAG, "TX %s #%04X gonderilemedi", type_name(p->type), p->msg_id);
        return;
    }
    // Coğrafi paket (ve hedef ben değilsem): sonraki kartın aktardığını duymayı bekle
    if (p->type != MSG_TYPE_HOPACK && is_geo(p) && !id_equal(p->dest_id, s_my_id)) {
        hopwait_add(p);
    }

    ESP_LOGI(TAG, "TX %s #%04X %08" PRIX32 "->%08" PRIX32 " hop=%d leg=%02X %s%s (%d bayt, %lld ms, hak %%%d)",
             type_name(p->type), p->msg_id, p->src_user, p->dest_user, p->hop_count, p->leg,
             p->type == MSG_TYPE_HOPACK ? "kisa" : ((p->flags & FLAG_FLOOD) ? "tasma" : "cografi"),
             (p->flags & FLAG_RETX) ? " TEKRAR" : "", len, (long long)(air_us / 1000), duty_percent_left());
}

// Sıradaki paketin önceliği: küçük olan önce gider.
// HOPACK en önde (karşı taraf bekliyor), sonra cevaplar, en son taşkın aktarmaları.
static int txq_prio(const txq_t *q)
{
    if (q->p.type == MSG_TYPE_HOPACK) return 0;
    if (q->p.type != MSG_TYPE_MESSAGE && q->p.type != MSG_TYPE_MOVED) return 1;
    if (!(q->p.flags & FLAG_FLOOD)) return 2;
    return 3;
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
        txq_t *q = &s_txq[i];
        if (!q->used || now < q->not_before_us) continue;
        if (best < 0 || txq_prio(q) < txq_prio(&s_txq[best]) ||
            (txq_prio(q) == txq_prio(&s_txq[best]) && q->order < s_txq[best].order)) {
            best = i;
        }
    }
    if (best < 0) {
        return;                                     // hazır paket yok
    }
    txq_t *q = &s_txq[best];
    bool relay = q->p.hop_count > 0 && !id_equal(q->p.source_id, s_my_id);

    // ---- Görev döngüsü ----
    int64_t need_us = lora_airtime_us(q->p.type == MSG_TYPE_HOPACK ? (int)sizeof(hop_ack_t)
                                                                   : packet_wire_len(&q->p));
    int left = duty_percent_left();
    if (relay && (q->p.flags & FLAG_FLOOD) && left < DUTY_SHED_PERCENT) {
        // Hak azaldı: başkalarının taşkınını bırak, kendi mesajlarıma ve coğrafi yola yer kalsın
        ESP_LOGW(TAG, "Gorev dongusu hakki %%%d: tasma aktarmasi #%04X birakildi", left, q->p.msg_id);
        q->used = false;
        return;
    }
    if (s_duty_tokens_us < need_us) {
        return;                                     // hak dolana kadar bekle (yasal sınır)
    }

    // ---- Dinle-sonra-konuş ----
    if (lora_channel_busy()) {
        // Başka biri konuşuyor. Bekleme, paket süresiyle ölçeklenir ve her denemede büyür
        // (herkes aynı anda tekrar denemesin). Çok ertelenen aktarma bırakılır.
        if (q->backoff < 8) q->backoff++;
        int slots = 1 << (q->backoff < 4 ? q->backoff : 4);         // 2, 4, 8, 16
        int wait_ms = 20 + esp_random() % (slots * 60);
        s_backoff_until_us = now + wait_ms * 1000LL;
        if (relay && q->backoff >= 8) {
            ESP_LOGW(TAG, "Kanal hep dolu: aktarma #%04X birakildi", q->p.msg_id);
            q->used = false;
        }
        return;
    }
    mesh_packet_t p = q->p;
    q->used = false;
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
// Ana ekran: kimlik, konum, kaç kişi bağlı, kaç mesaj saklanıyor, sanal menzil
static void show_home(void)
{
    char l3[32], l4[32];
    if (my_loc_known()) {
        // 4 ondalık (~11 m) ekrana sığar: "41.0151,28.9795"
        if (s_range_m > 0) {
            snprintf(l3, sizeof(l3), "%.4f,%.4f R%" PRIu32, s_my_lat / 1e6, s_my_lon / 1e6, s_range_m);
        } else {
            snprintf(l3, sizeof(l3), "%.4f,%.4f", s_my_lat / 1e6, s_my_lon / 1e6);
        }
    } else {
        snprintf(l3, sizeof(l3), "Konum: yok (tasma)");
    }
    // Hak = görev döngüsünden kalan yayın hakkı (yüzde)
    snprintf(l4, sizeof(l4), "Tel:%d Sak:%d Hak:%d%%", phone_count(), inbox_count(), duty_percent_left());
    char l1[32];
    if (!s_claimed) {
        // Kurulmamış kart: kurulum kodunu göster. Kartı kurmak için yanında olmak gerekir.
        snprintf(l1, sizeof(l1), "KURULUM KODU %06" PRIu32, s_setup_code);
    } else if (s_label[0] != '\0') {
        snprintf(l1, sizeof(l1), "%.21s", s_label);
    } else {
        snprintf(l1, sizeof(l1), "DUGUM - dinliyor");
    }
    display_show(l1, s_full_id, l3, l4);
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
    s_ble_queue = xQueueCreate(16, sizeof(ble_event_t));   // NVS app_main'de açıldı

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

// Şerit (elips) hesabı yapılabilir mi: paketin kaynağının ve hedefinin konumu belli mi?
static bool has_corridor(const mesh_packet_t *p)
{
    return loc_known(p->src_lat, p->src_lon) && loc_known(p->dest_lat, p->dest_lon);
}

// Cevap için ne kadar beklenmeli? Sabit 20 sn şehir ölçeğinde yetmiyordu: 12 atlamalık bir
// yolun gidiş-dönüşü ~22 sn sürer ve mesaj yoldayken gereksiz yedek taşkın başlardı.
// Şimdi hedefe olan mesafeden tahmini atlama sayısı çıkarılıyor.
static int e2e_timeout_ms(const mesh_packet_t *p)
{
    int hops;
    if (has_corridor(p)) {
        float d = dist_m(p->src_lat, p->src_lon, p->dest_lat, p->dest_lon);
        hops = 1 + (int)(d / HOP_PROGRESS_M);
        if (hops > GEO_MAX_HOPS) hops = GEO_MAX_HOPS;
    } else {
        hops = FLOOD_MAX_HOPS;
    }
    int ms = E2E_BASE_MS + 2 * hops * HOP_TIME_MS;  // gidiş + dönüş
    return ms > E2E_MAX_MS ? E2E_MAX_MS : ms;
}

// Mesajın kopyası da saklanır: cevap gelmezse taşkınla yeniden yollamak için
static void pending_add(const mesh_packet_t *msg, uint32_t user)
{
    for (int i = 0; i < PENDING_SIZE; i++) {
        if (!s_pending[i].used) {
            s_pending[i] = (pending_t){
                .used          = true,
                .msg_id        = msg->msg_id,
                .user          = user,
                .deadline_us   = esp_timer_get_time() + e2e_timeout_ms(msg) * 1000LL,
                .flood_retried = (msg->flags & FLAG_FLOOD) != 0,   // zaten taşkınsa yedeği yok
                .p             = *msg,
            };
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
// TAŞINAN KİŞİLER (bu karttan ayrılıp başka karta bağlananlar)
// =====================================================================

static binding_t *binding_find(uint32_t user)
{
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < BINDING_SIZE; i++) {
        binding_t *b = &s_bindings[i];
        if (b->used && b->user == user) {
            if (now - b->since_us > BINDING_TTL_US) {
                b->used = false;                    // çok eski: unut
                s_store_dirty = true;
                return NULL;
            }
            return b;
        }
    }
    return NULL;
}

static void binding_set(uint32_t user, const uint8_t *card, int32_t lat, int32_t lon)
{
    int slot = -1, oldest = 0;
    for (int i = 0; i < BINDING_SIZE; i++) {
        if (s_bindings[i].used && s_bindings[i].user == user) { slot = i; break; }
        if (!s_bindings[i].used && slot < 0) slot = i;
        if (s_bindings[i].since_us < s_bindings[oldest].since_us) oldest = i;
    }
    if (slot < 0) slot = oldest;                    // tablo dolu: en eskisinin üstüne yaz
    binding_t *b = &s_bindings[slot];
    b->used = true;
    b->user = user;
    id_copy(b->card, card);
    b->lat = lat;
    b->lon = lon;
    b->since_us = esp_timer_get_time();
    s_store_dirty = true;
}

// Kişi bu karta geri döndü: artık başka yere yönlendirme
static void binding_remove(uint32_t user)
{
    for (int i = 0; i < BINDING_SIZE; i++) {
        if (s_bindings[i].used && s_bindings[i].user == user) {
            s_bindings[i].used = false;
            s_store_dirty = true;
        }
    }
}

// =====================================================================
// TESLİM ETTİĞİM MESAJLAR (çift kopya kontrolü)
// =====================================================================

static delivered_t *delivered_find(const mesh_packet_t *p)
{
    for (int i = 0; i < DELIVERED_SIZE; i++) {
        if (s_delivered[i].used && s_delivered[i].msg_id == p->msg_id &&
            id_equal(s_delivered[i].source_id, p->source_id)) {
            return &s_delivered[i];
        }
    }
    return NULL;
}

// result: MSG_TYPE_ACK / MSG_TYPE_STORED / 0 (yönlendirildi). Varsa günceller.
static void delivered_set(const mesh_packet_t *p, uint8_t result, const char *who)
{
    delivered_t *d = delivered_find(p);
    if (d == NULL) {
        d = &s_delivered[s_delivered_next];
        s_delivered_next = (s_delivered_next + 1) % DELIVERED_SIZE;
    }
    id_copy(d->source_id, p->source_id);
    d->used   = true;
    d->msg_id = p->msg_id;
    d->result = result;
    snprintf(d->who, sizeof(d->who), "%s", who);
}

// =====================================================================
// SAKLAMA KUTUSU: bağlı olmayan kişiye gelenler
// =====================================================================

static void inbox_put(uint32_t user, uint8_t kind, const mesh_packet_t *p)
{
    int slot = -1, oldest = 0;
    for (int i = 0; i < INBOX_SIZE; i++) {
        inbox_t *e = &s_inbox[i];
        if (e->used && kind != INBOX_TIMEOUT && e->user == user && e->kind == kind &&
            e->p.msg_id == p->msg_id && id_equal(e->p.source_id, p->source_id)) {
            return;                                 // aynısı zaten saklanıyor
        }
    }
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
    s_store_dirty = true;
    ESP_LOGI(TAG, "  -> %08" PRIX32 " bagli degil, %s saklandi (%d/%d)",
             user, kind == INBOX_TIMEOUT ? "TIMEOUT" : type_name(kind), inbox_count(), INBOX_SIZE);
    show_home();
}

// ---- Kalıcı bellek: saklama kutusu + taşınma kayıtları ----
// Kartın saati açılışta sıfırdan başlar (gerçek saat yok): kayıtların yaşı saniye olarak
// saklanır, açılışta "şu kadar önce" diye geri kurulur. Kart kapalı kaldığı süre sayılmaz.
typedef struct __attribute__((packed)) {
    uint32_t      user;
    uint8_t       kind;
    uint32_t      age_s;
    mesh_packet_t p;
} inbox_saved_t;

typedef struct __attribute__((packed)) {
    uint32_t user;
    uint8_t  card[ID_LEN];
    int32_t  lat, lon;
    uint32_t age_s;
} binding_saved_t;

static void store_load(void)
{
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READONLY, &h) != ESP_OK) return;
    int64_t now = esp_timer_get_time();
    static inbox_saved_t si[INBOX_SIZE];
    size_t len = sizeof(si);
    int ni = 0, nb = 0;
    if (nvs_get_blob(h, "inbox", si, &len) == ESP_OK) {
        ni = (int)(len / sizeof(inbox_saved_t));
        for (int i = 0; i < ni && i < INBOX_SIZE; i++) {
            s_inbox[i] = (inbox_t){
                .used = true, .user = si[i].user, .kind = si[i].kind,
                .stored_us = now - (int64_t)si[i].age_s * 1000000, .p = si[i].p,
            };
        }
    }
    binding_saved_t sb[BINDING_SIZE];
    len = sizeof(sb);
    if (nvs_get_blob(h, "bind", sb, &len) == ESP_OK) {
        nb = (int)(len / sizeof(binding_saved_t));
        for (int i = 0; i < nb && i < BINDING_SIZE; i++) {
            binding_t *b = &s_bindings[i];
            b->used = true;
            b->user = sb[i].user;
            id_copy(b->card, sb[i].card);
            b->lat = sb[i].lat;
            b->lon = sb[i].lon;
            b->since_us = now - (int64_t)sb[i].age_s * 1000000;
        }
    }
    nvs_close(h);
    if (ni > 0 || nb > 0) ESP_LOGI(TAG, "Kalici bellek: %d saklanan kayit, %d tasinma kaydi yuklendi", ni, nb);
}

static void store_save_service(void)
{
    int64_t now = esp_timer_get_time();
    if (!s_store_dirty || now - s_store_saved_us < STORE_SAVE_US) return;
    static inbox_saved_t si[INBOX_SIZE];
    binding_saved_t sb[BINDING_SIZE];
    int ni = 0, nb = 0;
    for (int i = 0; i < INBOX_SIZE; i++) {
        if (!s_inbox[i].used) continue;
        si[ni].user  = s_inbox[i].user;
        si[ni].kind  = s_inbox[i].kind;
        si[ni].age_s = (uint32_t)((now - s_inbox[i].stored_us) / 1000000);
        si[ni].p     = s_inbox[i].p;
        ni++;
    }
    for (int i = 0; i < BINDING_SIZE; i++) {
        binding_t *b = &s_bindings[i];
        if (!b->used || now - b->since_us > BINDING_TTL_US) continue;
        sb[nb].user = b->user;
        id_copy(sb[nb].card, b->card);
        sb[nb].lat = b->lat;
        sb[nb].lon = b->lon;
        sb[nb].age_s = (uint32_t)((now - b->since_us) / 1000000);
        nb++;
    }
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READWRITE, &h) == ESP_OK) {
        if (ni > 0) nvs_set_blob(h, "inbox", si, ni * sizeof(inbox_saved_t)); else nvs_erase_key(h, "inbox");
        if (nb > 0) nvs_set_blob(h, "bind", sb, nb * sizeof(binding_saved_t)); else nvs_erase_key(h, "bind");
        nvs_commit(h);
        nvs_close(h);
    }
    s_store_dirty = false;
    s_store_saved_us = now;
}

// =====================================================================
// TELEFONA YAZILAN SATIRLAR
// =====================================================================

// MSG <no> <kimden> <kart> <atlama> <son aktaran|-> <enlem> <boylam> <ad>|<metin>
static bool send_msg_line(const phone_t *ph, const mesh_packet_t *p)
{
    char card12[16], relay12[16], lat[16], lon[16], line[192];
    id_hex12(p->source_id, card12, sizeof(card12));
    if (p->hop_count == 0 || id_is_zero(p->relay_id)) {
        snprintf(relay12, sizeof(relay12), "-");
    } else {
        id_hex12(p->relay_id, relay12, sizeof(relay12));
    }
    udeg_to_str(p->src_lat, lat, sizeof(lat));
    udeg_to_str(p->src_lon, lon, sizeof(lon));
    snprintf(line, sizeof(line), "MSG %04X %08" PRIX32 " %s %d %s %s %s %s|%s\n",
             p->msg_id, p->src_user, card12, p->hop_count, relay12, lat, lon, p->name, p->text);
    return ble_send_to(ph, line);
}

// Onay / saklandı / zaman aşımı satırı (gönderen kişinin telefonuna).
// ACK ve STORED'da cevabı veren kart (= alıcının GÜNCEL kartı) ve konumu da yazılır:
// telefon kişinin kartını buna göre günceller.
static bool send_status_line(const phone_t *ph, uint8_t kind, const mesh_packet_t *p)
{
    char line[128], card12[16], lat[16], lon[16];
    id_hex12(p->source_id, card12, sizeof(card12));
    udeg_to_str(p->src_lat, lat, sizeof(lat));
    udeg_to_str(p->src_lon, lon, sizeof(lon));
    if (kind == MSG_TYPE_ACK) {
        snprintf(line, sizeof(line), "ACK %04X %08" PRIX32 " %d %s %s %s %s\n",
                 p->msg_id, p->src_user, p->hop_count, card12, lat, lon, p->name);
    } else if (kind == MSG_TYPE_STORED) {
        snprintf(line, sizeof(line), "STORED %04X %08" PRIX32 " %d %s %s %s\n",
                 p->msg_id, p->src_user, p->hop_count, card12, lat, lon);
    } else {
        snprintf(line, sizeof(line), "TIMEOUT %04X\n", p->msg_id);
    }
    return ble_send_to(ph, line);
}

// INTRO <kimden> <kart> <enlem> <boylam> <ad>|<metin>   (tanışma isteği)
static bool send_intro_line(const phone_t *ph, const mesh_packet_t *p)
{
    char card12[16], lat[16], lon[16], line[160];
    id_hex12(p->source_id, card12, sizeof(card12));
    udeg_to_str(p->src_lat, lat, sizeof(lat));
    udeg_to_str(p->src_lon, lon, sizeof(lon));
    snprintf(line, sizeof(line), "INTRO %08" PRIX32 " %s %s %s %s|%s\n",
             p->src_user, card12, lat, lon, p->name, p->text);
    return ble_send_to(ph, line);
}

// DIRRES <sayı> [<kişi> <enlem> <boylam> <saat>]... <aranan ad>
// Konum ~1 km'ye yuvarlanmış: kişinin tam yeri ve kartı aramada verilmez.
static bool send_dirres_line(const phone_t *ph, const mesh_packet_t *p)
{
    int n = (uint8_t)p->text[0];
    if (n > DIR_MAX_RESULTS) n = DIR_MAX_RESULTS;
    char line[200], lat[16], lon[16];
    int len = snprintf(line, sizeof(line), "DIRRES %d", n);
    for (int i = 0; i < n; i++) {
        dir_hit_t h;
        memcpy(&h, p->text + 1 + i * sizeof(dir_hit_t), sizeof(h));
        udeg_to_str(h.lat, lat, sizeof(lat));
        udeg_to_str(h.lon, lon, sizeof(lon));
        len += snprintf(line + len, sizeof(line) - len, " %08" PRIX32 " %s %s %u", h.user, lat, lon, h.age_h);
    }
    snprintf(line + len, sizeof(line) - len, " %s\n", p->name);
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

// Taşınan kişiye ait paketi yeni kartına yollar.
// Yeni "bacak" numarası alır: yolda eski kopyayı görmüş kartlar bunu ayrı paket saysın.
static void forward_to_binding(const mesh_packet_t *p, const binding_t *b)
{
    mesh_packet_t f = *p;
    id_copy(f.dest_id, b->card);
    f.dest_lat  = b->lat;
    f.dest_lon  = b->lon;
    f.leg       = (uint8_t)(p->leg + 0x10);
    f.hop_count = 0;
    memset(f.relay_id, 0, ID_LEN);
    f.flags     = FLAG_FORWARDED | (loc_known(b->lat, b->lon) ? 0 : FLAG_FLOOD);

    char nshort[8];
    id_short(b->card, nshort, sizeof(nshort));
    ESP_LOGI(TAG, "  -> %08" PRIX32 " tasindi: %s #%04X yeni karta (%s) yonlendiriliyor",
             p->dest_user, type_name(p->type), p->msg_id, nshort);
    route(&f, 100 + esp_random() % 400);
}

// Gelen mesaja cevap paketi (ACK ya da STORED): mesajın geldiği karta ve kişiye geri gider.
// Cevap BU kartın kimliğini ve konumunu taşır: gönderen, kişinin şu an nerede olduğunu öğrenir.
static void send_reply(const mesh_packet_t *m, uint8_t type, const char *my_user_name)
{
    mesh_packet_t r = {0};
    r.type      = type;
    r.msg_id    = m->msg_id;                    // aynı numara: hangi mesajın cevabı olduğu belli
    // Aynı bacak: yedek denemeye (yeni bacak) verilen cevap da yeni sayılsın. Eskiden cevap hep
    // 0. bacaktı; ilk cevap yolda kaybolduysa tekrarı aracılarda "görüldü" diye atılıyordu.
    r.leg       = m->leg;
    id_copy(r.source_id, s_my_id);
    id_copy(r.dest_id, m->source_id);           // mesajı gönderen karta
    r.src_user  = m->dest_user;                 // cevaplayan: alıcı kişi
    r.dest_user = m->src_user;                  // gönderen kişiye
    r.hop_count = 0;
    r.src_lat   = s_my_lat;                     // ben (teslim eden kart) neredeyim
    r.src_lon   = s_my_lon;
    r.dest_lat  = m->src_lat;                   // gönderen kart nerede (mesajda yazıyordu)
    r.dest_lon  = m->src_lon;
    r.flags     = loc_known(r.dest_lat, r.dest_lon) ? 0 : FLAG_FLOOD;
    snprintf(r.name, sizeof(r.name), "%s", my_user_name);
    route(&r, 100 + esp_random() % 400);        // aracılarla çarpışmasın diye kısa bekleme
}

// "Paketini aldım": paketi bana yayan karta kısa onay. O kart yeniden yaymayı bırakır.
// Sadece coğrafi paketler için (taşkında örtük onay beklenmez).
static void send_hopack(const mesh_packet_t *p)
{
    if (!is_geo(p) || id_equal(p->relay_id, s_my_id)) {
        return;
    }
    mesh_packet_t a = {0};
    a.type      = MSG_TYPE_HOPACK;
    a.hop_count = p->type;                      // onaylanan paketin türü
    a.leg       = p->leg;
    a.msg_id    = p->msg_id;
    id_copy(a.source_id, p->source_id);
    id_copy(a.dest_id, p->relay_id);            // onayı bekleyen: paketi bana yayan
    txq_push(&a, 20 + esp_random() % 60);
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
    delivered_set(p, MSG_TYPE_ACK, ph->name);
    return true;
}

// Saklama kutusunda yeni kartı bilinen (taşınmış) kişilere ait kayıt varsa oraya aktarır.
// Ana döngüden çağrılır: gönderim sırası doluysa kalanlar bir sonraki tura kalır.
static void inbox_forward_moved(void)
{
    for (int i = 0; i < INBOX_SIZE; i++) {
        inbox_t *e = &s_inbox[i];
        if (!e->used) continue;
        binding_t *b = binding_find(e->user);
        if (b == NULL) continue;
        if (e->kind == INBOX_TIMEOUT) {
            e->used = false;                        // yerel bildirim, taşınamaz: bırak
            s_store_dirty = true;
            continue;
        }
        if (!txq_has_space()) return;
        forward_to_binding(&e->p, b);
        e->used = false;
        s_store_dirty = true;
        show_home();
    }
}

// MOVED: "src_user artık source_id kartına bağlı". Bu kart kişinin eski kartı.
static void handle_moved(const mesh_packet_t *p)
{
    uint32_t user = p->src_user;
    if (phone_by_user(user) != NULL) {
        // Kişi hâlâ bana bağlı görünüyor: Bluetooth kopmayı birkaç saniye geç fark eder.
        // Onay verme: yeni kart yedek denemesinde tekrar sorar, o zamana kadar bağlantı düşer.
        ESP_LOGW(TAG, "  -> %08" PRIX32 " hala bana bagli, TASINDI simdilik yok sayildi", user);
        send_hopack(p);                             // radyo düzeyinde aldım: yeniden yayma
        return;
    }
    binding_set(user, p->source_id, p->src_lat, p->src_lon);
    send_reply(p, MSG_TYPE_MOVED_ACK, p->name);     // "kaydettim": yeni kart telefona haber verir

    int waiting = 0;
    for (int i = 0; i < INBOX_SIZE; i++) {
        if (s_inbox[i].used && s_inbox[i].user == user && s_inbox[i].kind != INBOX_TIMEOUT) waiting++;
    }
    char l2[40], l3[40], l4[40], nshort[8];
    id_short(p->source_id, nshort, sizeof(nshort));
    snprintf(l2, sizeof(l2), "%.12s %08" PRIX32, p->name, user);
    snprintf(l3, sizeof(l3), "yeni kart: %s", nshort);
    snprintf(l4, sizeof(l4), "aktarilacak: %d", waiting);
    display_show("KISI TASINDI", l2, l3, l4);
    ESP_LOGI(TAG, "  -> %08" PRIX32 " artik %s kartinda, %d kayit aktarilacak", user, nshort, waiting);
    inbox_forward_moved();
}

// Bu karta gelmiş paket (LoRa'dan ya da aynı karttaki bir telefondan)
static void deliver_local(const mesh_packet_t *p)
{
    if (p->type == MSG_TYPE_MOVED) {
        handle_moved(p);
        return;
    }

    phone_t   *ph = phone_by_user(p->dest_user);
    binding_t *b  = (ph == NULL) ? binding_find(p->dest_user) : NULL;

    if (p->type == MSG_TYPE_MESSAGE) {
        delivered_t *d = delivered_find(p);
        if (d != NULL) {
            // Aynı mesajın ikinci kopyası (ör. taşkın yedeği): telefona tekrar verme.
            // Gönderen yeniden denediyse ilk cevabım kaybolmuştur: cevabı tekrarla.
            if (d->result != 0) {
                ESP_LOGI(TAG, "  -> #%04X zaten teslim edildi, cevap tekrarlaniyor", p->msg_id);
                send_reply(p, d->result, d->who);
            } else if (b != NULL) {
                // Yönlendirdiğim mesajın yeni bir kopyası (gönderenin yedek denemesi): ilk
                // yönlendirmem yolda kaybolmuş olabilir. Eskiden bu kopya atılıyordu, mesaj
                // kayboluyordu. Yeni bacak numarasıyla yeniden yönlendir (yeni kart kopyayı ayıklar).
                ESP_LOGI(TAG, "  -> #%04X daha once yonlendirilmisti, yeni kopya tekrar yonlendiriliyor", p->msg_id);
                forward_to_binding(p, b);
            }
            return;
        }
        if (ph != NULL && hand_message_to_phone(ph, p)) {
            return;
        }
        if (b != NULL) {
            // Kişi başka karta taşındı: oraya yolla. Cevabı (ACK/STORED) yeni kart verecek.
            forward_to_binding(p, b);
            delivered_set(p, 0, "");
            char l2[40], nshort[8], l3[40];
            id_short(b->card, nshort, sizeof(nshort));
            snprintf(l2, sizeof(l2), "%.9s>%08" PRIX32, p->name, p->dest_user);
            snprintf(l3, sizeof(l3), "yeni kart: %s", nshort);
            display_show("YONLENDIRILDI", l2, "kisi tasinmis", l3);
            return;
        }
        // Kişi bu karta bağlı değil: sakla, gönderene "bekliyor" de
        inbox_put(p->dest_user, MSG_TYPE_MESSAGE, p);
        send_reply(p, MSG_TYPE_STORED, "");
        delivered_set(p, MSG_TYPE_STORED, "");
        char l2[40];
        snprintf(l2, sizeof(l2), "%.9s>%08" PRIX32, p->name, p->dest_user);
        display_show("MESAJ SAKLANDI", l2, "kisi bagli degil", "baglaninca iletilecek");
        return;
    }

    if (p->type == MSG_TYPE_DIR_RESULT) {
        // Arama sonucu: arayan kişi hâlâ bağlıysa ona yaz (bağlı değilse uygulama yeniden arar)
        if (ph != NULL) send_dirres_line(ph, p);
        ESP_LOGI(TAG, "  -> rehber sonucu: '%s' icin %d kisi", p->name, (uint8_t)p->text[0]);
        return;
    }

    if (p->type == MSG_TYPE_INTRO) {
        // İki rehber noktasından iki kopya gelebilir: bir kez ver
        if (delivered_find(p) != NULL) {
            ESP_LOGI(TAG, "  -> tanisma istegi #%04X zaten verildi", p->msg_id);
            return;
        }
        delivered_set(p, MSG_TYPE_INTRO, "");
        char l2[40];
        snprintf(l2, sizeof(l2), "%.12s > %08" PRIX32, p->name, p->dest_user);
        if (ph != NULL && send_intro_line(ph, p)) {
            display_show("TANISMA ISTEGI", l2, "telefona iletildi", "");
        } else if (b != NULL) {
            forward_to_binding(p, b);
        } else {
            inbox_put(p->dest_user, MSG_TYPE_INTRO, p);
            display_show("TANISMA ISTEGI", l2, "kisi bagli degil", "baglaninca iletilecek");
        }
        return;
    }

    if (p->type == MSG_TYPE_MOVED_ACK) {
        // Eski kart taşınmayı kaydetti. Telefon artık o karta haber vermeyi bırakabilir.
        pending_done(p->msg_id, p->dest_user);
        char card12[16], line[48], oshort[8];
        id_hex12(p->source_id, card12, sizeof(card12));
        id_short(p->source_id, oshort, sizeof(oshort));
        snprintf(line, sizeof(line), "MOVED %s\n", card12);
        if (ph != NULL) ble_send_to(ph, line);      // bağlı değilse telefon sonra yeniden dener
        ESP_LOGI(TAG, "  -> eski kart %s tasinmayi kaydetti", oshort);
        char l3[40];
        snprintf(l3, sizeof(l3), "eski kart: %s", oshort);
        display_show("TASINMA ONAYLANDI", ph != NULL ? ph->name : "", l3, "");
        return;
    }

    // ACK ya da STORED: bu karttaki (ya da buradan taşınmış) birinin mesajının sonucu
    pending_done(p->msg_id, p->dest_user);
    if (ph != NULL && send_status_line(ph, p->type, p)) {
        // telefona yazıldı
    } else if (b != NULL) {
        forward_to_binding(p, b);
    } else {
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
        } else if (e->kind == MSG_TYPE_INTRO) {
            ok = send_intro_line(ph, &e->p);
        } else {
            ok = send_status_line(ph, e->kind, &e->p);
        }
        if (!ok) {
            break;                                  // telefon yazılamıyor: kalsın, sonra denenir
        }
        e->used = false;
        s_store_dirty = true;
        delivered++;
    }
    return delivered;
}

// =====================================================================
// KART KURULUMU: yönetici şifresi ve yer adı
// =====================================================================
//
// Neden? Konum yanlış girilirse kartın paketleri yanlış yöne yönlendirilir; bunu herkes
// değiştirebilmemeli. Akış:
//   - Kurulmamış kart ekranında 6 haneli KURULUM KODU gösterir (her açılışta yeni).
//     Kodu ancak kartın yanındaki kişi görür: uzaktan biri kartı "sahiplenemez".
//   - Kuran kişi kodu ve yeni şifreyi girer (CLAIM). Kart şifrenin özetini NVS'e yazar.
//   - Sonra her yönetici girişi CHAL/ADMIN ile: kart rastgele bir sayı verir, telefon
//     SHA-256(sayı || şifre özeti) yollar. Şifre havadan gitmez, cevap tekrar kullanılamaz.
//   - 5 yanlış denemede 5 dakika kilit. Şifre unutulursa BOOT düğmesi 5 sn basılı tutulur.

static void bytes_to_hex(const uint8_t *in, int n, char *out)
{
    for (int i = 0; i < n; i++) sprintf(out + 2 * i, "%02X", in[i]);
    out[2 * n] = '\0';
}

// Tam 2n hex karakter okur (ardından boşluk ya da satır sonu gelmeli)
static bool hex_to_bytes(const char *s, uint8_t *out, int n)
{
    for (int i = 0; i < 2 * n; i++) {
        if (!isxdigit((unsigned char)s[i])) return false;
    }
    if (s[2 * n] != '\0' && s[2 * n] != ' ') return false;
    for (int i = 0; i < n; i++) {
        char b[3] = { s[2 * i], s[2 * i + 1], 0 };
        out[i] = (uint8_t)strtoul(b, NULL, 16);
    }
    return true;
}

static void sha256_two(const uint8_t *a, size_t alen, const uint8_t *b, size_t blen, uint8_t out[32])
{
    psa_hash_operation_t op = PSA_HASH_OPERATION_INIT;
    size_t olen = 0;
    psa_hash_setup(&op, PSA_ALG_SHA_256);
    psa_hash_update(&op, a, alen);
    psa_hash_update(&op, b, blen);
    psa_hash_finish(&op, out, 32, &olen);
}

// Zamanlama saldırısına karşı: her baytı karşılaştır, erken çıkma
static bool ct_equal(const uint8_t *a, const uint8_t *b, int n)
{
    uint8_t d = 0;
    for (int i = 0; i < n; i++) d |= a[i] ^ b[i];
    return d == 0;
}

// Kurulmamış kart için yeni kurulum kodu ve tuz
static void new_setup_code(void)
{
    s_setup_code = esp_random() % 1000000;
    esp_fill_random(s_pw_salt, sizeof(s_pw_salt));
}

static bool admin_locked(phone_t *ph)
{
    int64_t now = esp_timer_get_time();
    if (now < s_admin_lock_until_us) {
        char reply[48];
        snprintf(reply, sizeof(reply), "ERR kilitli %lld sn\n", (long long)((s_admin_lock_until_us - now) / 1000000));
        ble_send_to(ph, reply);
        return true;
    }
    return false;
}

static void admin_fail(void)
{
    if (++s_admin_fails >= ADMIN_MAX_FAILS) {
        s_admin_fails = 0;
        s_admin_lock_until_us = esp_timer_get_time() + ADMIN_LOCK_US;
        ESP_LOGW(TAG, "Cok fazla yanlis sifre: yonetici girisi 5 dk kilitlendi");
        display_show("YONETICI KILIDI", "cok fazla yanlis", "deneme: 5 dk", "bekleyin");
    }
}

// Kart ayarı değiştiren komutlar için: kurulu değilse ya da giriş yoksa reddet
static bool require_admin(phone_t *ph)
{
    if (!s_claimed) {
        ble_send_to(ph, "ERR once kart kurulumu\n");
        return false;
    }
    if (!ph->admin) {
        ble_send_to(ph, "ERR yetki yok\n");
        return false;
    }
    return true;
}

// Yer adı: harf, rakam, boşluk ve . , - / (komut satırını bozmasın)
static void clean_label(const char *in, char *out, int out_size)
{
    int j = 0;
    for (int i = 0; in[i] != '\0' && j < out_size - 1 && j < LABEL_MAX; i++) {
        unsigned char c = (unsigned char)in[i];
        if (isalnum(c) || c == ' ' || c == '.' || c == ',' || c == '-' || c == '/') out[j++] = (char)c;
    }
    while (j > 0 && out[j - 1] == ' ') j--;
    out[j] = '\0';
}

// BOOT düğmesi 5 sn basılı: şifre silinir, kart "kurulmamış" olur (fiziksel erişim gerekir)
static void reset_button_service(void)
{
    static int64_t pressed_since = 0;               // 0 = basılı değil, -1 = sıfırlandı, bırakılmasını bekle
    int64_t now = esp_timer_get_time();
    if (gpio_get_level(RESET_BUTTON_GPIO) != 0) {
        pressed_since = 0;
        return;
    }
    if (pressed_since == 0) {
        pressed_since = now;
    } else if (pressed_since > 0 && now - pressed_since >= RESET_HOLD_US) {
        pressed_since = -1;
        s_claimed = false;
        s_admin_fails = 0;
        s_admin_lock_until_us = 0;
        new_setup_code();
        settings_save();
        for (int i = 0; i < MAX_PHONES; i++) s_phones[i].admin = false;
        ESP_LOGW(TAG, "BOOT dugmesi: yonetici sifresi sifirlandi");
        display_show("SIFRE SIFIRLANDI", "kart yeniden", "kurulabilir", "");
        vTaskDelay(pdMS_TO_TICKS(1500));
        show_home();
    }
}

// =====================================================================
// COĞRAFİ REHBER (ad -> kişinin kartı)
// =====================================================================
//
// Hiçbir kart bütün kişileri tutmaz. Ad bir özetle (hash) şehirde sabit bir noktaya
// çevrilir; o ada ait kayıtları o noktaya EN YAKIN kart tutar. Kayıt da arama da
// o noktaya mevcut coğrafi yönlendirmeyle gider: yeni bir yayılma yöntemi yok.
//
// Rehber kartı nasıl belli olur? Nokta paketini yayan kart, ondan sonra hedefe daha yakın
// bir kartın aktardığını duymazsa (örtük onay gelmezse) noktaya en yakın kart odur:
// paketi kendisi işler.

typedef struct {
    bool     used;
    char     name[NICK_MAX + 1];     // küçük harfe çevrilmiş ad
    uint32_t user;
    uint8_t  card[ID_LEN];           // kişinin kartı
    int32_t  lat, lon;               // kartının konumu
    int64_t  updated_us;
} dir_entry_t;
static dir_entry_t s_dir[DIR_SIZE];
static bool    s_dir_dirty = false;
static int64_t s_dir_saved_us = 0;

// NVS'e yazılan biçim: yaş (sn) saklanır, açılışta saate çevrilir
typedef struct __attribute__((packed)) {
    char     name[NICK_MAX + 1];
    uint32_t user;
    uint8_t  card[ID_LEN];
    int32_t  lat, lon;
    uint32_t age_s;
} dir_saved_t;

// "  Ayse  Kaya " -> "ayse kaya": büyük/küçük harf ve fazla boşluk aramayı bozmasın
static void dir_norm(const char *in, char *out, int out_size)
{
    int j = 0;
    bool space = false;
    for (int i = 0; in[i] != '\0' && j < out_size - 1 && j < NICK_MAX; i++) {
        unsigned char c = (unsigned char)in[i];
        if (isalnum(c)) {
            if (space && j > 0) out[j++] = ' ';
            if (j < out_size - 1) out[j++] = (char)tolower(c);
            space = false;
        } else if (c == ' ') {
            space = true;
        }
    }
    out[j] = '\0';
}

static uint32_t fnv1a(const char *s, uint32_t seed)
{
    uint32_t h = 2166136261u;
    for (; *s; s++) {
        h ^= (uint8_t)*s;
        h *= 16777619u;
    }
    // Tohum özetten SONRA eklenir ve iki tur karıştırılır (murmur3 fmix). Tohum başta
    // verilince iki yedek noktanın enlemleri birbirine yakın çıkabiliyordu.
    h += seed * 0x9E3779B9u;
    for (int r = 0; r < 2; r++) {
        h ^= h >> 16; h *= 0x85ebca6bu; h ^= h >> 13; h *= 0xc2b2ae35u; h ^= h >> 16;
    }
    return h;
}

// Adın rehber noktası (replica 0 ve 1 iki ayrı nokta)
static void dir_point(const char *norm, int replica, int32_t *lat, int32_t *lon)
{
    uint32_t a = fnv1a(norm, 1u + 2u * (uint32_t)replica);
    uint32_t b = fnv1a(norm, 2u + 2u * (uint32_t)replica);
    *lat = DIR_LAT_MIN + (int32_t)(a % (uint32_t)(DIR_LAT_MAX - DIR_LAT_MIN));
    *lon = DIR_LON_MIN + (int32_t)(b % (uint32_t)(DIR_LON_MAX - DIR_LON_MIN));
}

static void dir_load(void)
{
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READONLY, &h) != ESP_OK) return;
    static dir_saved_t saved[DIR_SIZE];
    size_t len = sizeof(saved);
    if (nvs_get_blob(h, "dir", saved, &len) == ESP_OK) {
        int n = (int)(len / sizeof(dir_saved_t));
        int64_t now = esp_timer_get_time();
        for (int i = 0; i < n && i < DIR_SIZE; i++) {
            dir_entry_t *e = &s_dir[i];
            e->used = true;
            memcpy(e->name, saved[i].name, sizeof(e->name));
            e->name[NICK_MAX] = '\0';
            e->user = saved[i].user;
            id_copy(e->card, saved[i].card);
            e->lat = saved[i].lat;
            e->lon = saved[i].lon;
            e->updated_us = now - (int64_t)saved[i].age_s * 1000000;
        }
        ESP_LOGI(TAG, "Rehber: %d kayit yuklendi", n);
    }
    nvs_close(h);
}

// Kayıt değiştiyse en fazla 10 sn'de bir NVS'e yaz (flash yıpranmasın)
static void dir_save_service(void)
{
    int64_t now = esp_timer_get_time();
    if (!s_dir_dirty || now - s_dir_saved_us < 10 * 1000000LL) return;
    static dir_saved_t saved[DIR_SIZE];
    int n = 0;
    for (int i = 0; i < DIR_SIZE; i++) {
        dir_entry_t *e = &s_dir[i];
        if (!e->used || now - e->updated_us > DIR_TTL_US) continue;
        memcpy(saved[n].name, e->name, sizeof(saved[n].name));
        saved[n].user = e->user;
        id_copy(saved[n].card, e->card);
        saved[n].lat = e->lat;
        saved[n].lon = e->lon;
        saved[n].age_s = (uint32_t)((now - e->updated_us) / 1000000);
        n++;
    }
    nvs_handle_t h;
    if (nvs_open("mesh", NVS_READWRITE, &h) == ESP_OK) {
        if (n > 0) nvs_set_blob(h, "dir", saved, n * sizeof(dir_saved_t));
        else nvs_erase_key(h, "dir");
        nvs_commit(h);
        nvs_close(h);
    }
    s_dir_dirty = false;
    s_dir_saved_us = now;
}

static int dir_count(void)
{
    int n = 0;
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < DIR_SIZE; i++) {
        if (s_dir[i].used && now - s_dir[i].updated_us <= DIR_TTL_US) n++;
    }
    return n;
}

static void dir_put(const char *norm, uint32_t user, const uint8_t *card, int32_t lat, int32_t lon)
{
    int slot = -1, oldest = 0;
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < DIR_SIZE; i++) {
        dir_entry_t *e = &s_dir[i];
        if (e->used && e->user == user && strcmp(e->name, norm) == 0) { slot = i; break; }
        if ((!e->used || now - e->updated_us > DIR_TTL_US) && slot < 0) slot = i;
        if (s_dir[i].updated_us < s_dir[oldest].updated_us) oldest = i;
    }
    if (slot < 0) slot = oldest;                    // dolu: en eski kaydın üstüne yaz
    dir_entry_t *e = &s_dir[slot];
    e->used = true;
    snprintf(e->name, sizeof(e->name), "%s", norm);
    e->user = user;
    id_copy(e->card, card);
    e->lat = lat;
    e->lon = lon;
    e->updated_us = now;
    s_dir_dirty = true;
}

static void dir_del(const char *norm, uint32_t user)
{
    for (int i = 0; i < DIR_SIZE; i++) {
        if (s_dir[i].used && s_dir[i].user == user && strcmp(s_dir[i].name, norm) == 0) {
            s_dir[i].used = false;
            s_dir_dirty = true;
        }
    }
}

// Kişinin en güncel kaydı (ad ne olursa olsun): tanışma isteğini iletmek için
static dir_entry_t *dir_find_user(uint32_t user)
{
    dir_entry_t *best = NULL;
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < DIR_SIZE; i++) {
        dir_entry_t *e = &s_dir[i];
        if (e->used && e->user == user && now - e->updated_us <= DIR_TTL_US &&
            (best == NULL || e->updated_us > best->updated_us)) {
            best = e;
        }
    }
    return best;
}

static int32_t coarse_udeg(int32_t v)
{
    if (v == LOC_UNKNOWN) return v;
    return (int32_t)(llround((double)v / DIR_COARSE_UDEG) * DIR_COARSE_UDEG);
}

static int txq_free_count(void)
{
    int n = 0;
    for (int i = 0; i < TXQ_SIZE; i++) {
        if (!s_txq[i].used) n++;
    }
    return n;
}

// Bu karttan rehber noktasına paket yollar (her nokta için bir kopya, aynı numara, bacak = nokta)
static void dir_send(uint8_t type, const char *point_name, uint32_t src_user, uint32_t dest_user,
                     const char *name_field, const char *text)
{
    uint16_t id = s_next_msg_id++;
    for (int r = 0; r < DIR_REPLICAS; r++) {
        mesh_packet_t p = {0};
        p.type      = type;
        p.msg_id    = id;
        p.leg       = (uint8_t)r;
        id_copy(p.source_id, s_my_id);              // dest_id hepsi 0: "nokta paketi"
        p.src_user  = src_user;
        p.dest_user = dest_user;
        p.src_lat   = s_my_lat;                     // cevap / tanışma kabulü bu karta dönecek
        p.src_lon   = s_my_lon;
        int32_t plat, plon;                         // paketli yapının alanına adres verilemez
        dir_point(point_name, r, &plat, &plon);
        p.dest_lat  = plat;
        p.dest_lon  = plon;
        snprintf(p.name, sizeof(p.name), "%s", name_field);
        snprintf(p.text, sizeof(p.text), "%s", text);
        txq_push(&p, r * 150);                      // iki kopya aynı anda kanala çıkmasın
    }
}

static bool dir_near_point(const mesh_packet_t *p);

// Ben bu paketin rehber kartıyım (noktaya en yakın): işle.
static void dir_home_handle(const mesh_packet_t *p)
{
    // Aynı paketi iki kez işleme (tekrar yayınlar, gecikmiş kopyalar)
    static struct { uint8_t src[ID_LEN]; uint16_t id; uint8_t type, leg; } done[8];
    static int done_next = 0;
    for (int i = 0; i < 8; i++) {
        if (done[i].id == p->msg_id && done[i].type == p->type && done[i].leg == p->leg &&
            id_equal(done[i].src, p->source_id)) {
            return;
        }
    }
    id_copy(done[done_next].src, p->source_id);
    done[done_next].id = p->msg_id; done[done_next].type = p->type; done[done_next].leg = p->leg;
    done_next = (done_next + 1) % 8;

    char norm[NICK_MAX + 1], l2[40], l3[40];
    dir_norm(p->name, norm, sizeof(norm));

    if (p->type == MSG_TYPE_DIR_REG) {
        if (p->text[0] == 'D') {
            dir_del(norm, p->src_user);
            ESP_LOGI(TAG, "REHBER: '%s' %08" PRIX32 " silindi", norm, p->src_user);
        } else {
            dir_put(norm, p->src_user, p->source_id, p->src_lat, p->src_lon);
            ESP_LOGI(TAG, "REHBER: '%s' %08" PRIX32 " kaydedildi (%d kayit)", norm, p->src_user, dir_count());
        }
        snprintf(l2, sizeof(l2), "%.12s", norm);
        snprintf(l3, sizeof(l3), "kayit: %d", dir_count());
        display_show("REHBER KAYDI", l2, p->text[0] == 'D' ? "silindi" : "kaydedildi", l3);
        // Noktaya en yakın kart kayıt ve arama için aynı kart çıkmayabilir (kayıp, çakışma, yeni
        // açılan kart). Kaydı tek atlamalık yerel yayınla noktanın çevresindeki kartlara da yaz:
        // aramayı hangi yakın kart karşılarsa karşılasın kayıt onda olsun. Simülasyonda kayıt
        // ve arama aynı noktada farklı kartlara düşüyor, arama "0 kişi" dönüyordu.
        mesh_packet_t c = *p;
        c.flags     = FLAG_LOCAL;
        c.leg       = (uint8_t)(p->leg | LEG_LOCAL);
        c.hop_count = (uint8_t)(p->hop_count + 1);
        memset(c.relay_id, 0, ID_LEN);
        txq_push(&c, 100 + esp_random() % 300);
        return;
    }

    if (p->type == MSG_TYPE_DIR_QUERY) {
        // En son kaydolan en fazla 3 kişi; konumları ~1 km'ye yuvarlanır, kart verilmez
        mesh_packet_t r = {0};
        r.type      = MSG_TYPE_DIR_RESULT;
        r.msg_id    = p->msg_id;
        r.leg       = p->leg;
        id_copy(r.source_id, s_my_id);
        id_copy(r.dest_id, p->source_id);
        r.dest_user = p->src_user;
        r.src_lat   = s_my_lat;
        r.src_lon   = s_my_lon;
        r.dest_lat  = p->src_lat;
        r.dest_lon  = p->src_lon;
        r.flags     = loc_known(r.dest_lat, r.dest_lon) ? 0 : FLAG_FLOOD;
        snprintf(r.name, sizeof(r.name), "%s", norm);
        int64_t now = esp_timer_get_time();
        bool taken[DIR_SIZE] = {0};
        int n = 0;
        while (n < DIR_MAX_RESULTS) {
            int best = -1;
            for (int i = 0; i < DIR_SIZE; i++) {
                dir_entry_t *e = &s_dir[i];
                if (taken[i] || !e->used || now - e->updated_us > DIR_TTL_US || strcmp(e->name, norm) != 0) continue;
                if (best < 0 || e->updated_us > s_dir[best].updated_us) best = i;
            }
            if (best < 0) break;
            taken[best] = true;
            dir_hit_t h = {
                .user  = s_dir[best].user,
                .lat   = coarse_udeg(s_dir[best].lat),
                .lon   = coarse_udeg(s_dir[best].lon),
                .age_h = (uint16_t)((now - s_dir[best].updated_us) / (3600LL * 1000000)),
            };
            memcpy(r.text + 1 + n * sizeof(dir_hit_t), &h, sizeof(h));
            n++;
        }
        r.text[0] = (char)n;
        if (n == 0 && !dir_near_point(p)) {
            // Noktaya uzağım: rehber olmam büyük ihtimalle yayınımın duyulmamasından (yoğun ağda
            // çakışma). Gerçek rehber kartı da cevap verecek; "0 kişi" cevabım onu gölgelemesin.
            // Kayıt bende varsa (az kartlı ağ: masadaki 3 kart) yukarıda bulunur ve cevap verilir.
            ESP_LOGI(TAG, "REHBER: '%s' bende yok ve noktaya uzagim: cevap vermiyorum", norm);
            return;
        }
        ESP_LOGI(TAG, "REHBER: '%s' arandi, %d kisi bulundu", norm, n);
        snprintf(l2, sizeof(l2), "%.12s", norm);
        snprintf(l3, sizeof(l3), "bulunan: %d", n);
        display_show("REHBER ARAMASI", l2, l3, "");
        route(&r, 50 + esp_random() % 100);
        return;
    }

    if (p->type == MSG_TYPE_INTRO) {
        // Arayan kişinin kartını bilmeden yolladığı istek: kişinin kartına ben iletirim.
        dir_entry_t *e = dir_find_user(p->dest_user);
        if (e == NULL) {
            ESP_LOGW(TAG, "REHBER: tanisma istegi, %08" PRIX32 " rehberde yok", p->dest_user);
            return;
        }
        mesh_packet_t f = *p;
        id_copy(f.dest_id, e->card);
        f.dest_lat  = e->lat;
        f.dest_lon  = e->lon;
        f.leg       = (uint8_t)(p->leg + 0x10);
        f.hop_count = 0;
        memset(f.relay_id, 0, ID_LEN);
        f.flags     = FLAG_FORWARDED | (loc_known(e->lat, e->lon) ? 0 : FLAG_FLOOD);
        ESP_LOGI(TAG, "REHBER: tanisma istegi %08" PRIX32 " kisisinin kartina iletiliyor", p->dest_user);
        route(&f, 50 + esp_random() % 100);
    }
}

// =====================================================================
// TELEFONDAN GELEN KOMUTLAR
// =====================================================================

static void handle_command(phone_t *ph, char *line)
{
    ESP_LOGI(TAG, "BLE<[%d] %s", ph->conn, line);
    char reply[128];
    char card12[16], lat[16], lon[16];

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
        binding_remove(user);                       // bu karta (geri) geldi: yönlendirme bitti

        id_hex12(s_my_id, card12, sizeof(card12));
        udeg_to_str(s_my_lat, lat, sizeof(lat));
        udeg_to_str(s_my_lon, lon, sizeof(lon));
        // ID <kart> <kişi> <enlem> <boylam> <menzil> <kurulu 0/1> <yer adı|->
        snprintf(reply, sizeof(reply), "ID %s %08" PRIX32 " %s %s %" PRIu32 " %d %s\n",
                 card12, user, lat, lon, s_range_m, s_claimed ? 1 : 0, s_label[0] ? s_label : "-");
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

    // ---- SEND <kart> <kişi> <enlem> <boylam> <metin>: mesaj gönder ----
    if (strncmp(line, "SEND ", 5) == 0) {
        uint8_t  dest_card[ID_LEN];
        uint32_t dest_user;
        int32_t  dest_lat, dest_lon;
        const char *s = line + 5;
        if (!hex12_to_id(s, dest_card)) {
            ble_send_to(ph, "ERR kart hatali\n");
            return;
        }
        s = next_token(s);
        if (!hex8_to_user(s, &dest_user)) {
            ble_send_to(ph, "ERR kisi hatali\n");
            return;
        }
        s = next_token(s);
        if (!str_to_udeg(s, true, &dest_lat)) {
            ble_send_to(ph, "ERR enlem hatali\n");
            return;
        }
        s = next_token(s);
        if (!str_to_udeg(s, false, &dest_lon)) {
            ble_send_to(ph, "ERR boylam hatali\n");
            return;
        }
        const char *text = next_token(s);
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
        msg.src_lat   = s_my_lat;
        msg.src_lon   = s_my_lon;
        msg.dest_lat  = dest_lat;
        msg.dest_lon  = dest_lon;
        // Hedefin yeri bilinmiyorsa pusula yok: sınırlı atlamalı taşkın
        msg.flags     = loc_known(dest_lat, dest_lon) ? 0 : FLAG_FLOOD;
        snprintf(msg.name, sizeof(msg.name), "%s", ph->name);
        snprintf(msg.text, sizeof(msg.text), "%s", text);   // 47 karakterde kesilir

        // Önce SENT: telefon mesaj numarasını öğrensin (sonraki ACK/STORED bu numarayla gelir)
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

        pending_add(&msg, ph->user);
        txq_push(&msg, 0);                          // kanal boşalınca yayılır
        display_show(l1, l2, l3, (msg.flags & FLAG_FLOOD) ? "tasma, onay bekl." : "cografi, onay bekl.");
        return;
    }

    // ---- CHAL: yönetici girişi / kurulum için tek kullanımlık sayı ----
    // CHAL <tuz> <sayı> <kurulu 0/1>
    if (strcmp(line, "CHAL") == 0) {
        esp_fill_random(ph->nonce, sizeof(ph->nonce));
        ph->nonce_valid = true;
        char salt_hex[40], nonce_hex[40];
        bytes_to_hex(s_pw_salt, sizeof(s_pw_salt), salt_hex);
        bytes_to_hex(ph->nonce, sizeof(ph->nonce), nonce_hex);
        snprintf(reply, sizeof(reply), "CHAL %s %s %d\n", salt_hex, nonce_hex, s_claimed ? 1 : 0);
        ble_send_to(ph, reply);
        return;
    }

    // ---- CLAIM <kurulum kodu> <şifre özeti>: kartı ilk kez kur ----
    // Şifre özeti = SHA-256(tuz || şifre), 64 hex. Kod kartın ekranında yazıyor.
    if (strncmp(line, "CLAIM ", 6) == 0) {
        if (s_claimed) {
            ble_send_to(ph, "ERR kart zaten kurulu\n");
            return;
        }
        if (admin_locked(ph)) return;
        char *end;
        unsigned long code = strtoul(line + 6, &end, 10);
        uint8_t hash[32];
        if (end != line + 12 || *end != ' ' || !hex_to_bytes(end + 1, hash, 32)) {
            ble_send_to(ph, "ERR bicim: CLAIM <kod> <ozet>\n");
            return;
        }
        if (code != s_setup_code) {
            admin_fail();
            ESP_LOGW(TAG, "Kurulum kodu yanlis");
            ble_send_to(ph, "ERR kurulum kodu yanlis\n");
            return;
        }
        memcpy(s_pw_hash, hash, sizeof(s_pw_hash));
        s_claimed = true;
        s_admin_fails = 0;
        ph->admin = true;                           // kuran kişi yönetici olarak devam eder
        settings_save();
        ESP_LOGW(TAG, "Kart kuruldu (yonetici sifresi kaydedildi)");
        ble_send_to(ph, "OK CLAIM\n");
        show_home();
        return;
    }

    // ---- ADMIN <cevap>: yönetici girişi. Cevap = SHA-256(sayı || şifre özeti) ----
    if (strncmp(line, "ADMIN ", 6) == 0) {
        if (!s_claimed) {
            ble_send_to(ph, "ERR once kart kurulumu\n");
            return;
        }
        if (admin_locked(ph)) return;
        uint8_t resp[32], expected[32];
        if (!ph->nonce_valid || !hex_to_bytes(line + 6, resp, 32)) {
            ble_send_to(ph, "ERR once CHAL\n");
            return;
        }
        ph->nonce_valid = false;                    // sayı bir kez kullanılır
        sha256_two(ph->nonce, sizeof(ph->nonce), s_pw_hash, sizeof(s_pw_hash), expected);
        if (!ct_equal(resp, expected, 32)) {
            admin_fail();
            ESP_LOGW(TAG, "Yonetici sifresi yanlis");
            ble_send_to(ph, "ERR sifre yanlis\n");
            return;
        }
        s_admin_fails = 0;
        ph->admin = true;
        ESP_LOGW(TAG, "Yonetici girisi: %s", ph->name);
        ble_send_to(ph, "OK ADMIN\n");
        return;
    }

    // ---- SETPASS <yeni şifre özeti>: şifre değiştir (tuz aynı kalır) ----
    if (strncmp(line, "SETPASS ", 8) == 0) {
        if (!require_admin(ph)) return;
        uint8_t hash[32];
        if (!hex_to_bytes(line + 8, hash, 32)) {
            ble_send_to(ph, "ERR ozet hatali\n");
            return;
        }
        memcpy(s_pw_hash, hash, sizeof(s_pw_hash));
        settings_save();
        ble_send_to(ph, "OK SETPASS\n");
        return;
    }

    // ---- SETLABEL <yer adı> | SETLABEL - : kartın adresi / yer adı ----
    if (strncmp(line, "SETLABEL ", 9) == 0) {
        if (!require_admin(ph)) return;
        const char *t = line + 9;
        if (strcmp(t, "-") == 0) s_label[0] = '\0';
        else clean_label(t, s_label, sizeof(s_label));
        settings_save();
        snprintf(reply, sizeof(reply), "OK SETLABEL %s\n", s_label[0] ? s_label : "-");
        ble_send_to(ph, reply);
        show_home();
        return;
    }

    // ---- DIRREG: adımla rehbere kaydol (ad = HELLO'daki ad) ----
    if (strcmp(line, "DIRREG") == 0 || strncmp(line, "DIRDEL ", 7) == 0) {
        bool del = line[3] == 'D';
        char norm[NICK_MAX + 1];
        dir_norm(del ? line + 7 : ph->name, norm, sizeof(norm));
        if (norm[0] == '\0') {
            ble_send_to(ph, "ERR ad bos\n");
            return;
        }
        if (txq_free_count() < DIR_REPLICAS) {
            ble_send_to(ph, "ERR kart mesgul\n");
            return;
        }
        dir_send(MSG_TYPE_DIR_REG, norm, ph->user, 0, norm, del ? "D" : "A");
        ble_send_to(ph, del ? "OK DIRDEL\n" : "OK DIRREG\n");
        ESP_LOGI(TAG, "Rehber %s: '%s' %08" PRIX32, del ? "silme" : "kaydi", norm, ph->user);
        return;
    }

    // ---- DIRFIND <ad>: rehberde ara (sonuç sonra DIRRES ile gelir) ----
    if (strncmp(line, "DIRFIND ", 8) == 0) {
        char norm[NICK_MAX + 1];
        dir_norm(line + 8, norm, sizeof(norm));
        int64_t now = esp_timer_get_time();
        if (norm[0] == '\0') {
            ble_send_to(ph, "ERR ad bos\n");
            return;
        }
        if (ph->last_dir_us != 0 && now - ph->last_dir_us < 5 * 1000000LL) {
            ble_send_to(ph, "ERR cok sik arama\n");  // ağı aramayla doldurmasın
            return;
        }
        if (txq_free_count() < DIR_REPLICAS) {
            ble_send_to(ph, "ERR kart mesgul\n");
            return;
        }
        ph->last_dir_us = now;
        dir_send(MSG_TYPE_DIR_QUERY, norm, ph->user, 0, norm, "");
        snprintf(reply, sizeof(reply), "OK DIRFIND %s\n", norm);
        ble_send_to(ph, reply);
        return;
    }

    // ---- INTRO <kişi> <onun adı>|<mesaj>: tanışma isteği (rehber üzerinden) ----
    if (strncmp(line, "INTRO ", 6) == 0) {
        uint32_t target;
        if (!hex8_to_user(line + 6, &target)) {
            ble_send_to(ph, "ERR kisi hatali\n");
            return;
        }
        const char *rest = next_token(line + 6);
        const char *bar = strchr(rest, '|');
        if (bar == NULL || bar == rest) {
            ble_send_to(ph, "ERR bicim: INTRO <kisi> <ad>|<mesaj>\n");
            return;
        }
        char tname[NICK_MAX + 8], norm[NICK_MAX + 1];
        int nlen = (int)(bar - rest) < (int)sizeof(tname) - 1 ? (int)(bar - rest) : (int)sizeof(tname) - 1;
        memcpy(tname, rest, nlen);
        tname[nlen] = '\0';
        dir_norm(tname, norm, sizeof(norm));
        if (txq_free_count() < DIR_REPLICAS) {
            ble_send_to(ph, "ERR kart mesgul\n");
            return;
        }
        // Kişi bu karttaysa rehbere gitmeye gerek yok: doğrudan ver
        if (phone_by_user(target) != NULL) {
            mesh_packet_t in = {0};
            in.type = MSG_TYPE_INTRO;
            in.msg_id = s_next_msg_id++;
            id_copy(in.source_id, s_my_id);
            id_copy(in.dest_id, s_my_id);
            in.src_user = ph->user;
            in.dest_user = target;
            in.src_lat = s_my_lat;
            in.src_lon = s_my_lon;
            snprintf(in.name, sizeof(in.name), "%s", ph->name);
            snprintf(in.text, sizeof(in.text), "%s", bar + 1);
            deliver_local(&in);
        } else {
            dir_send(MSG_TYPE_INTRO, norm, ph->user, target, ph->name, bar + 1);
        }
        snprintf(reply, sizeof(reply), "OK INTRO %08" PRIX32 "\n", target);
        ble_send_to(ph, reply);
        return;
    }

    // ---- SETLOC <enlem> <boylam> | SETLOC - : bu kartın konumu (yönetici) ----
    if (strncmp(line, "SETLOC ", 7) == 0) {
        if (!require_admin(ph)) return;
        int32_t new_lat, new_lon = LOC_UNKNOWN;
        const char *s = line + 7;
        if (!str_to_udeg(s, true, &new_lat)) {
            ble_send_to(ph, "ERR enlem hatali\n");
            return;
        }
        if (new_lat != LOC_UNKNOWN) {
            if (!str_to_udeg(next_token(s), false, &new_lon) || new_lon == LOC_UNKNOWN) {
                ble_send_to(ph, "ERR boylam hatali\n");
                return;
            }
        }
        s_my_lat = new_lat;
        s_my_lon = new_lon;
        settings_save();
        udeg_to_str(s_my_lat, lat, sizeof(lat));
        udeg_to_str(s_my_lon, lon, sizeof(lon));
        snprintf(reply, sizeof(reply), "OK SETLOC %s %s\n", lat, lon);
        ble_send_to(ph, reply);
        ESP_LOGW(TAG, "Kart konumu: %s %s", lat, lon);
        show_home();
        return;
    }

    // ---- SETRANGE <metre>: sanal menzil (0 = kapalı) ----
    if (strncmp(line, "SETRANGE ", 9) == 0) {
        if (!require_admin(ph)) return;
        char *end;
        unsigned long m = strtoul(line + 9, &end, 10);
        if (end == line + 9 || (*end != '\0' && *end != ' ') || m > 1000000UL) {
            ble_send_to(ph, "ERR menzil hatali\n");
            return;
        }
        s_range_m = (uint32_t)m;
        settings_save();
        snprintf(reply, sizeof(reply), "OK SETRANGE %" PRIu32 "\n", s_range_m);
        ble_send_to(ph, reply);
        ESP_LOGW(TAG, "Sanal menzil: %" PRIu32 " m", s_range_m);
        show_home();
        return;
    }

    // ---- PREV <kart> <enlem> <boylam>: önceki kartım (taşındım) ----
    if (strncmp(line, "PREV ", 5) == 0) {
        uint8_t prev_card[ID_LEN];
        int32_t prev_lat, prev_lon;
        const char *s = line + 5;
        if (!hex12_to_id(s, prev_card)) {
            ble_send_to(ph, "ERR kart hatali\n");
            return;
        }
        s = next_token(s);
        if (!str_to_udeg(s, true, &prev_lat) || !str_to_udeg(next_token(s), false, &prev_lon)) {
            ble_send_to(ph, "ERR konum hatali\n");
            return;
        }
        id_hex12(prev_card, card12, sizeof(card12));
        if (id_equal(prev_card, s_my_id)) {
            snprintf(reply, sizeof(reply), "OK PREV %s\nMOVED %s\n", card12, card12);   // zaten buradaydı
            ble_send_to(ph, reply);
            return;
        }
        if (!txq_has_space() || !pending_has_space()) {
            ble_send_to(ph, "ERR kart mesgul\n");
            return;
        }
        // Eski karta "bu kişi artık bende" de. Eskiden şehir çapında taşkındı (600 kartta
        // ~600 yayın); şimdi mesaj gibi coğrafi gider ve eski kart MOVED_ACK ile cevap verir.
        // Cevap gelmezse bir kez şeritli taşkınla denenir, o da olmazsa telefona MOVEFAIL.
        mesh_packet_t mv = {0};
        mv.type      = MSG_TYPE_MOVED;
        mv.flags     = loc_known(prev_lat, prev_lon) ? 0 : FLAG_FLOOD;
        mv.msg_id    = s_next_msg_id++;
        id_copy(mv.source_id, s_my_id);
        id_copy(mv.dest_id, prev_card);
        mv.src_user  = ph->user;
        mv.src_lat   = s_my_lat;                    // yeni kart (ben) neredeyim
        mv.src_lon   = s_my_lon;
        mv.dest_lat  = prev_lat;
        mv.dest_lon  = prev_lon;
        snprintf(mv.name, sizeof(mv.name), "%s", ph->name);
        pending_add(&mv, ph->user);
        txq_push(&mv, 0);

        // OK PREV = "yola çıktı". Asıl sonuç sonra gelir: MOVED <kart> ya da MOVEFAIL <kart>.
        snprintf(reply, sizeof(reply), "OK PREV %s\n", card12);
        ble_send_to(ph, reply);
        char pshort[8], l2[40], l3[40];
        id_short(prev_card, pshort, sizeof(pshort));
        snprintf(l2, sizeof(l2), "%.12s geldi", ph->name);
        snprintf(l3, sizeof(l3), "eski kart: %s", pshort);
        display_show("TASINMA BILDIRILDI", l2, l3, "");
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

// Paket bu kartın kaynak-hedef şeridinde mi? (sınırlı taşkın, LAR fikri)
// Elips: |ben-kaynak| + |ben-hedef| <= D + pay. Şehrin öbür ucundaki kartlar taşkına katılmaz.
static bool in_corridor(const mesh_packet_t *p, float *excess_m)
{
    float d  = dist_m(p->src_lat, p->src_lon, p->dest_lat, p->dest_lon);
    float m  = dist_m(s_my_lat, s_my_lon, p->src_lat, p->src_lon) +
               dist_m(s_my_lat, s_my_lon, p->dest_lat, p->dest_lon);
    float pad = d / 4 > CORRIDOR_PAD_M ? d / 4 : CORRIDOR_PAD_M;
    *excess_m = m - d;
    return m <= d + pad;
}

// Aracı olarak paketi tekrar yayar (atlama hakkı varsa).
// Coğrafi pakette sadece hedefe YAKLAŞAN kart aktarır.
// Taşkında herkes aktarır ama: şerit dışındakiler susar, atlama sınırı türe göre değişir.
static bool answered(const mesh_packet_t *p);

static void relay_packet(const mesh_packet_t *p, int rssi)
{
    char l3[40], l4[40], dshort[8];
    id_short(p->dest_id, dshort, sizeof(dshort));
    snprintf(l3, sizeof(l3), "%s > kart %s", type_name(p->type), dshort);

    int delay_ms;
    if (answered(p)) {
        // Bu isteğin hedefe ulaştığını (cevabını) duydum: aktarmak boşa yayın
        ESP_LOGI(TAG, "  -> #%04X hedefe zaten ulasti (cevabini duydum): aktarmiyorum, susuyorum", p->msg_id);
        return;
    }
    if (!is_geo(p)) {
        // Yönlendirilmiş pakette (eski kart / rehber kartı -> kişinin kartı) kaynak konumu,
        // mesajı ilk yazan kartın konumudur; paket ise yönlendiren karttan yola çıkar. Şerit
        // kaynak-hedef arasına çizilirse yönlendiren kartın çevresi şeridin dışında kalabilir ve
        // taşkın daha başlamadan söner (kişi göndericinin ters yönüne taşındıysa). Bu yüzden
        // yönlendirilmiş pakette şerit uygulanmaz; taşkın sınırlı atlama ve susturma ile söner.
        bool corridor = has_corridor(p) && !(p->flags & FLAG_FORWARDED);
        int max_hops = corridor ? CORRIDOR_MAX_HOPS
                     : ((p->flags & FLAG_FORWARDED) && has_corridor(p)) ? FORWARD_FLOOD_MAX_HOPS
                     : FLOOD_MAX_HOPS;
        if (corridor && !my_loc_known()) max_hops = FLOOD_MAX_HOPS;   // şeridi ölçemem: kısa tut
        if (p->hop_count >= max_hops) {
            ESP_LOGW(TAG, "  -> tasma atlama siniri doldu (%d), paket olur", p->hop_count);
            return;
        }
        float excess = 0;
        if (corridor && my_loc_known() && !in_corridor(p, &excess)) {
            ESP_LOGI(TAG, "  -> serit disindayim (%.0f m fazla yol): tasmaya katilmiyorum", excess);
            display_show("Paket var, hedef", "ben degilim", l3, "serit disi: susuyorum");
            return;
        }
        // Bekleme penceresi yayın süresinden uzun: komşuların kopyalarını duyup
        // FLOOD_SUPPRESS_COUNT'a ulaşırsam kendiminkini iptal edebileyim.
        delay_ms = 100 + esp_random() % (2 * LORA_MAX_AIRTIME_MS + 300);
        snprintf(l4, sizeof(l4), "%ddBm %s", rssi, corridor ? "seritli tasma" : "tasma");
        ESP_LOGI(TAG, "  -> aracilik (%s), %d ms sonra", corridor ? "seritli tasma" : "tasma", delay_ms);
    } else if (p->hop_count >= GEO_MAX_HOPS) {
        ESP_LOGW(TAG, "  -> cografi atlama siniri doldu (%d), paket olur", p->hop_count);
        return;
    } else if (!my_loc_known()) {
        // Konumum yok, yaklaşıp yaklaşmadığımı bilemem. En son ben konuşayım:
        // konumu bilinen yakın bir kart yayarsa susturulurum.
        delay_ms = 800 + esp_random() % 200;
        snprintf(l4, sizeof(l4), "konumsuz, bekliyor");
        ESP_LOGI(TAG, "  -> konumum yok, en sona birakiyorum");
    } else {
        float d_me = dist_m(s_my_lat, s_my_lon, p->dest_lat, p->dest_lon);
        float d_prev = INFINITY;                    // yayanın yeri bilinmiyorsa her konum "daha yakın"
        if (loc_known(p->tx_lat, p->tx_lon)) {
            d_prev = dist_m(p->tx_lat, p->tx_lon, p->dest_lat, p->dest_lon);
        }
        if (!(d_me + GEO_MARGIN_M < d_prev)) {
            ESP_LOGI(TAG, "  -> uzaklasiyorum (ben %.0f m, yayan %.0f m): susuyorum", d_me, d_prev);
            display_show("Paket var, hedef", "ben degilim", l3, "uzaktayim: susuyorum");
            return;
        }
        // İlk yayında yalnız hedef yönündeki dilim aday (birbirini duyan kartlar).
        // Yeniden yayında (TEKRAR) dilim kalkar: dilimde kimse yoksa yan yollar da denenir.
        if (!(p->flags & FLAG_RETX) && !isinf(d_prev) && !in_sector(p)) {
            ESP_LOGI(TAG, "  -> yaklasiyorum ama dilim disindayim: ilk yayinda susuyorum");
            display_show("Paket var, hedef", "ben degilim", l3, "dilim disi: bekliyor");
            return;
        }
        // Hedefe ne kadar yakınsam o kadar az beklerim: en çok ilerleten ilk konuşur,
        // ötekiler onu duyunca susar (maybe_suppress). Adaylar arasındaki fark CAD'in
        // yakalayabileceği kadar büyük (onlarca ms) olsun diye pencere 600 ms.
        float ratio = isinf(d_prev) ? 1.0f : d_me / d_prev;    // 0..1
        delay_ms = 100 + (int)(600.0f * ratio) + esp_random() % 60;
        snprintf(l4, sizeof(l4), "%ddBm yaklasiyor", rssi);
        ESP_LOGI(TAG, "  -> yaklasiyorum (ben %.0f m, yayan %.0f m): %d ms sonra", d_me, d_prev, delay_ms);
    }
    display_show("Paket var, hedef", "ben degilim", l3, l4);

    mesh_packet_t relay = *p;
    relay.hop_count++;                              // bir atlama daha
    relay.flags &= ~FLAG_RETX;                      // yeniden yayın işareti benim yayınıma geçmez
    if (txq_push(&relay, delay_ms)) {
        seen_mark_relayed(p, relay.hop_count);      // tekrar (RETX) gelirse HOPACK verebilirim
    }
}

// Aynı paketin yeniden yayınını beklemeyi bırak (hedefe daha yakın biri devraldı)
static void hopwait_cancel(const mesh_packet_t *p)
{
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (w->used && w->p.msg_id == p->msg_id && w->p.type == p->type && w->p.leg == p->leg &&
            id_equal(w->p.source_id, p->source_id)) {
            w->used = false;
        }
    }
}

// Aynı paketi başka bir kart yaydı. Sırada benim de bekleyen kopyam varsa:
//   - coğrafi: o kart hedefe benden yakınsa benim yaymam gereksiz, iptal et;
//   - taşkın: aynı kopyayı FLOOD_SUPPRESS_COUNT kez duyduysam çevrem zaten kapsanmış, iptal et.
static void maybe_suppress(const mesh_packet_t *heard)
{
    txq_t *q = txq_find_same(heard);
    if (q == NULL || id_equal(q->p.source_id, s_my_id) || q->p.hop_count == 0) {
        return;                                     // bekleyen aktarmam yok (kendi paketlerime dokunma)
    }
    if (!is_geo(heard)) {
        q->heard++;
        if (q->heard >= FLOOD_SUPPRESS_COUNT) {
            q->used = false;
            seen_mark_suppressed(heard);
            ESP_LOGI(TAG, "  -> ayni tasma kopyasi %d kez duyuldu: kopyam iptal", q->heard);
        }
        return;
    }
    if (!loc_known(heard->tx_lat, heard->tx_lon)) {
        return;
    }
    float d_heard = dist_m(heard->tx_lat, heard->tx_lon, heard->dest_lat, heard->dest_lon);
    float d_me = my_loc_known() ? dist_m(s_my_lat, s_my_lon, heard->dest_lat, heard->dest_lon) : INFINITY;
    if (d_heard < d_me) {
        q->used = false;
        seen_mark_suppressed(heard);                // aktaran o; tekrar gelirse o onaylar
        hopwait_cancel(heard);                      // (bu bir yeniden yayınımsa) takibi de bırak
        ESP_LOGI(TAG, "  -> hedefe daha yakin kart yaydi (%.0f m < %.0f m): kopyam iptal", d_heard, d_me);
    }
}

// ---- Örtük onay: duyduğum paket, beklediğim bir yayınımın ilerlediğini gösteriyor mu? ----
static uint8_t reply_type_of(uint8_t type)
{
    if (type == MSG_TYPE_MOVED) return MSG_TYPE_MOVED_ACK;
    return 0;
}

// Cevabı duyulmuş (hedefe ulaşmış) istekler: (gönderen kart, mesaj no, istek türü).
// Teslimden sonra hedefin çevresinde kalan yan kopyalar, "sonraki kart duyulmadı" deyip yedek
// taşkın başlatıyordu: 600 kartlık simülasyonda teslim edilmiş tek mesaj için ~400 fazla yayın.
typedef struct { uint8_t src[ID_LEN]; uint16_t msg_id; uint8_t type; bool used; } answered_t;
#define ANSWERED_SIZE 32
static answered_t s_answered[ANSWERED_SIZE];
static int s_answered_next;

static bool answered(const mesh_packet_t *p)
{
    // Yönlendirilmiş kopya (eski karttan yeni karta) aynı mesaj numarasını taşır ama ayrı bir
    // yolculuktur: önceki cevaplar onu durdurmamalı.
    if (p->flags & FLAG_FORWARDED) return false;
    for (int i = 0; i < ANSWERED_SIZE; i++) {
        const answered_t *a = &s_answered[i];
        if (a->used && a->msg_id == p->msg_id && a->type == p->type && id_equal(a->src, p->source_id)) return true;
    }
    return false;
}

// Hedefin cevabını duydum (ACK/STORED/MOVED_ACK): isteği hedefe taşımak için sırada bekleyen
// kopyam artık gereksiz (hedef paketi zaten almış).
static void reply_heard(const mesh_packet_t *p)
{
    uint8_t req;
    if (p->type == MSG_TYPE_ACK || p->type == MSG_TYPE_STORED) req = MSG_TYPE_MESSAGE;
    else if (p->type == MSG_TYPE_MOVED_ACK) req = MSG_TYPE_MOVED;
    else return;
    // Yalnızca kesin teslim (ACK, TASINMA-ONAY) kaydedilir: SAKLANDI'dan sonra mesaj kişi
    // taşınınca yeni karta yönlenebilir.
    if (p->type != MSG_TYPE_STORED) {
        answered_t *a = &s_answered[s_answered_next];
        s_answered_next = (s_answered_next + 1) % ANSWERED_SIZE;
        memcpy(a->src, p->dest_id, ID_LEN);
        a->msg_id = p->msg_id;
        a->type   = req;
        a->used   = true;
    }
    // Bu istek için örtük onay beklemem de gereksiz: yeniden yayma, yedek taşkın başlatma
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (w->used && w->p.type == req && w->p.msg_id == p->msg_id && id_equal(w->p.source_id, p->dest_id)) {
            w->used = false;
        }
    }
    for (int i = 0; i < TXQ_SIZE; i++) {
        txq_t *q = &s_txq[i];
        if (q->used && q->p.type == req && q->p.msg_id == p->msg_id && q->p.hop_count > 0 &&
            id_equal(q->p.source_id, p->dest_id) && !id_equal(q->p.source_id, s_my_id)) {
            q->used = false;
            seen_mark_suppressed(&q->p);
            ESP_LOGI(TAG, "  -> #%04X hedefin cevabini duydum: aktarma kopyam iptal", p->msg_id);
        }
    }
}

static void hopwait_heard(const mesh_packet_t *p)
{
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (!w->used || w->p.msg_id != p->msg_id) continue;
        bool ok = false;
        if (p->type == w->p.type && id_equal(p->source_id, w->p.source_id)) {
            // Aynı paket: sonraki kart aktardı (daha çok atlama) ya da hedef yönlendirdi (yeni bacak)
            ok = (p->leg == w->p.leg && p->hop_count > w->p.hop_count) ||
                 ((p->leg >> 4) > (w->p.leg >> 4));
            // Aynı paketi hedefe benden daha yakın bir kart yaydı (aynı atlamada da olsa):
            // paket benim önüme geçti, yeniden yaymam gereksiz. (İki aday birbirini duymadan
            // ikisi de aktardığında ikinci kol eskiden boşuna tekrar ve taşkın yapıyordu.)
            if (!ok && p->leg == w->p.leg && is_geo(p) && my_loc_known() && loc_known(p->tx_lat, p->tx_lon)) {
                float d_tx = dist_m(p->tx_lat, p->tx_lon, p->dest_lat, p->dest_lon);
                float d_me = dist_m(s_my_lat, s_my_lon, p->dest_lat, p->dest_lon);
                ok = d_tx + GEO_MARGIN_M < d_me;
            }
        } else if (id_equal(p->dest_id, w->p.source_id)) {
            // Hedefin cevabı: mesaja ACK/STORED, MOVED'e MOVED_ACK
            ok = (w->p.type == MSG_TYPE_MESSAGE && (p->type == MSG_TYPE_ACK || p->type == MSG_TYPE_STORED)) ||
                 (reply_type_of(w->p.type) != 0 && p->type == reply_type_of(w->p.type));
        }
        if (ok) {
            w->used = false;
            ESP_LOGI(TAG, "  -> ortuk onay: #%04X %s ilerledi", w->p.msg_id, type_name(w->p.type));
        }
    }
}

static void hopack_heard(const hop_ack_t *a)
{
    // Başkasına giden onay: o paketi biri zaten aldı ve aktardı. Sırada bekleyen kopyam varsa
    // (yeniden yayında aday olmuştum) gereksiz, iptal et.
    mesh_packet_t k = {0};
    id_copy(k.source_id, a->source_id);
    k.msg_id = a->msg_id;
    k.type = a->acked_type;
    k.leg = a->leg;
    txq_t *q = txq_find_same(&k);
    if (q != NULL && q->p.hop_count > 0 && !id_equal(q->p.source_id, s_my_id) && !id_equal(a->to_id, s_my_id)) {
        q->used = false;
        seen_mark_suppressed(&k);
        ESP_LOGI(TAG, "  -> #%04X baskasi aldi (ATLAMA-ONAY duydum): kopyam iptal", a->msg_id);
    }
    // Aynı onayı başkası verdi: benim sıradaki onayım gereksiz (onay yağmuru çarpışmasın)
    for (int i = 0; i < TXQ_SIZE; i++) {
        txq_t *h = &s_txq[i];
        if (h->used && h->p.type == MSG_TYPE_HOPACK && h->p.msg_id == a->msg_id &&
            h->p.hop_count == a->acked_type && h->p.leg == a->leg &&
            id_equal(h->p.source_id, a->source_id) && id_equal(h->p.dest_id, a->to_id)) {
            h->used = false;
        }
    }
    if (!id_equal(a->to_id, s_my_id)) return;
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (w->used && w->p.msg_id == a->msg_id && w->p.type == a->acked_type &&
            w->p.leg == a->leg && id_equal(w->p.source_id, a->source_id)) {
            w->used = false;
            ESP_LOGI(TAG, "RX ATLAMA-ONAY #%04X %s", a->msg_id, type_name(a->acked_type));
        }
    }
}

// Son NEIGH_TTL içinde duyduğum farklı komşu sayısı
static int neigh_fresh_count(void)
{
    int c = 0;
    for (int i = 0; i < NEIGH_SIZE; i++) if (neigh_fresh(&s_neigh[i])) c++;
    return c;
}

static bool dir_near_point(const mesh_packet_t *p)
{
    if (!my_loc_known()) return false;
    float r = 1.5f * range_estimate();
    if (r < DIR_HOME_MIN_M) r = DIR_HOME_MIN_M;
    return dist_m(s_my_lat, s_my_lon, p->dest_lat, p->dest_lon) <= r;
}

// Onayı gelmeyen yayınlarımı yeniden yayar. Ana döngüden çağrılır.
static void hopwait_service(void)
{
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < HOPWAIT_SIZE; i++) {
        hopwait_t *w = &s_hopwait[i];
        if (!w->used || now < w->deadline_us) continue;
        if (w->retries_left == 0) {
            w->used = false;
            bool closer_known = is_geo(&w->p) && progress_neighbor_known(&w->p);
            if (is_point_packet(&w->p) && !closer_known) {
                // Noktaya benden yakın kart yok: rehber kartı benim. Konumu girilmemiş kart da
                // (masadaki deneme düzeni) rehber olabilir; yoksa rehber hiç çalışmaz.
                ESP_LOGI(TAG, "  -> #%04X %s: noktaya en yakin kart benim, rehber olarak isliyorum",
                         w->p.msg_id, type_name(w->p.type));
                dir_home_handle(&w->p);
                continue;
            }
            // Eskiden nokta paketinde "aktarma duymadım" = "rehber benim" sayılıyordu. Yoğun ya da
            // kayıplı ağda yayını duyulmayan HER kart (şehrin öbür ucundaki gönderen bile)
            // kendini rehber sanıp "0 kişi" cevabı veriyordu: simülasyonda tek arama için 13 kart.
            // Uygulama iki cevap gelince beklemeyi bıraktığı için gerçek sonuç kayboluyordu.
            // Şimdi noktaya benden yakın komşu biliyorsam rehber olmam; aşağıda bekleyip yeniden denerim.
            // Komşu tablom henüz boşsa (kart yeni açıldı, az trafik duydu) "hedefe yakın komşu
            // bilmiyorum" boşluk demek değildir. Eskiden bu durumda hemen şeritli taşkın
            // başlıyordu: 600 kartlık simülasyonda açılıştan sonraki ilk mesaj teslim edildiği
            // halde yan kopyalar ~400 fazla yayın yaptırıyordu. Önce bekleyip bir kez daha dene.
            bool cold = is_geo(&w->p) && !closer_known && neigh_fresh_count() < NEIGH_WARM_MIN;
            if ((closer_known || cold) && !w->congest_retry) {
                // Hedefe benden yakın komşularım var: duyulmamam büyük ihtimalle çakışma. Hemen
                // taşkın başlatmak yükü katlar (yeni çakışmalar, yeni taşkınlar). Kanal sakinleşsin
                // diye uzun ve rastgele bekleyip bir kez daha dene; o da duyulmazsa aşağıdaki yol.
                w->used          = true;
                w->congest_retry = true;
                w->retries_left  = 1;
                w->deadline_us   = now + (CONGEST_WAIT_MIN_MS + esp_random() % CONGEST_WAIT_SPAN_MS) * 1000LL;
                ESP_LOGW(TAG, "  -> #%04X %s: ileride komsu var, cakisma olabilir: bekleyip yeniden deneniyor",
                         w->p.msg_id, type_name(w->p.type));
                continue;
            }
            if (is_point_packet(&w->p)) {
                // Noktaya yakın komşu var ama ikinci deneme de duyulmadı: rehber ben değilim,
                // bırak. Öbür rehber noktasına giden kopya ve uygulamanın yeniden araması var.
                ESP_LOGW(TAG, "  -> #%04X %s: noktaya daha yakin komsu var ama duyulmadi, birakildi",
                         w->p.msg_id, type_name(w->p.type));
                continue;
            }
            if (answered(&w->p)) continue;          // hedef zaten aldı (cevabını duydum)
            if (cold) {
                // Bekleyip yeniden denedim, hâlâ ilerleyen komşu duymadım ve tablom soğuk: buradan
                // taşkın başlatmıyorum. Ana kopya başka yoldan gitmiş olabilir; gitmediyse
                // göndericinin uçtan uca yedeği (seritli taşkın) devreye girer.
                ESP_LOGW(TAG, "  -> #%04X %s: komsu tablom bos, tasma baslatmiyorum (uctan uca yedek devrede)",
                         w->p.msg_id, type_name(w->p.type));
                continue;
            }
            if (is_geo(&w->p) && !(w->p.leg & LEG_RECOVERY)) {
                // Benden hedefe yakın komşu yok (coğrafi yönlendirmenin "boşluk" durumu) ya da
                // yayınlarım hep kayboldu. Eskiden paket burada ölüyor, kaynak ancak uçtan uca
                // süre dolunca (~30 sn) taşkınla deniyordu. Şimdi buradan şeritli taşkın başlar:
                // taşkın engelin etrafından dolanır. Yeni bacak: yolda coğrafi kopyayı görenler
                // bunu ayrı paket sayar.
                mesh_packet_t f = w->p;
                f.flags = (uint8_t)((f.flags | FLAG_FLOOD) & ~FLAG_RETX);
                f.leg  |= LEG_RECOVERY;
                if (seen_find(&f) != NULL) {
                    // Başka bir kart bu paket için kurtarma taşkınını zaten başlattı (ben de duydum)
                    ESP_LOGI(TAG, "  -> #%04X %s: kurtarma tasmasi zaten basladi", w->p.msg_id, type_name(w->p.type));
                    continue;
                }
                if (txq_push(&f, esp_random() % 100)) {
                    ESP_LOGW(TAG, "  -> #%04X %s: hedefe yakin komsu yok, buradan seritli tasma basliyor",
                             w->p.msg_id, type_name(w->p.type));
                }
                continue;
            }
            ESP_LOGW(TAG, "  -> #%04X %s icin sonraki kart duyulmadi, birakildi (uctan uca yedek devrede)",
                     w->p.msg_id, type_name(w->p.type));
            continue;
        }
        if (txq_find_same(&w->p) != NULL || !txq_has_space()) {
            w->deadline_us = now + 200 * 1000LL;   // zaten sırada ya da sıra dolu: biraz sonra bak
            continue;
        }
        w->retries_left--;
        mesh_packet_t r = w->p;
        r.flags |= FLAG_RETX;                       // alanlar "bu tekrar" bilsin: aldıysa HOPACK versin
        w->deadline_us = now + 10 * 1000000LL;     // yayılınca mesh_send_now gerçek süreyi koyar
        txq_push(&r, esp_random() % 100);
        ESP_LOGW(TAG, "  -> #%04X %s: sonraki kart duyulmadi, yeniden yayiliyor (kalan %d)",
                 r.msg_id, type_name(r.type), w->retries_left);
    }
}

static void handle_packet(mesh_packet_t *p, int rssi)
{
    char info[32];
    hop_info(p, info, sizeof(info));
    ESP_LOGI(TAG, "RX %s #%04X %08" PRIX32 "->%08" PRIX32 " leg=%02X %s%s (%s) rssi=%d",
             type_name(p->type), p->msg_id, p->src_user, p->dest_user, p->leg,
             (p->flags & FLAG_FLOOD) ? "tasma" : "cografi", (p->flags & FLAG_RETX) ? " TEKRAR" : "",
             info, rssi);

    // ---- 0. Sanal menzil (masa testi) ----
    // Yayan kart, konumlara göre menzilimin dışındaysa bu paketi hiç duymamışım gibi davran.
    // Kuyruğa eklemeden çıkıyoruz: menzil içindeki bir aracıdan gelen kopya kabul edilsin.
    if (s_range_m > 0 && my_loc_known() && loc_known(p->tx_lat, p->tx_lon)) {
        float d = dist_m(s_my_lat, s_my_lon, p->tx_lat, p->tx_lon);
        if (d > (float)s_range_m) {
            ESP_LOGI(TAG, "  -> sanal menzil disi (%.0f m > %" PRIu32 " m): duyulmadi sayildi", d, s_range_m);
            return;
        }
    }

    neigh_heard(p->tx_lat, p->tx_lon);

    // ---- Yerel rehber kopyası: aktarılmaz, onaylanmaz; noktaya yakınsam kaydı ben de tutarım ----
    if (p->flags & FLAG_LOCAL) {
        if (seen_before(p)) return;
        if (p->type == MSG_TYPE_DIR_REG && (dir_near_point(p) || !my_loc_known())) {
            char norm[NICK_MAX + 1];
            dir_norm(p->name, norm, sizeof(norm));
            if (p->text[0] == 'D') dir_del(norm, p->src_user);
            else dir_put(norm, p->src_user, p->source_id, p->src_lat, p->src_lon);
            ESP_LOGI(TAG, "  -> rehber kaydinin yerel kopyasi: '%s' %08" PRIX32 " %s", norm, p->src_user,
                     p->text[0] == 'D' ? "silindi" : "kaydedildi");
        }
        return;
    }

    // ---- 1. Örtük onay: bu paket, beklediğim bir yayınımın ilerlediğini mi gösteriyor? ----
    hopwait_heard(p);
    reply_heard(p);

    bool for_me = id_equal(p->dest_id, s_my_id);

    // ---- 2. Kopya kontrolü (ve gerekiyorsa bekleyen kopyamı sustur) ----
    if (seen_before(p)) {
        if (!for_me) {
            maybe_suppress(p);
        }
        // Yayan, benim aktarmamı (ya da cevabımı) duymamış ve tekrar yaymış: "aldım" de.
        seen_entry_t *e = seen_find(p);
        uint16_t tx_d10 = tx_dest_d10(p, p->tx_lat, p->tx_lon);
        // Bu paketin yayandan DAHA İLERİDE (hedefe daha yakın) bir kopyasını duydum mu?
        // Öyleyse paket yayanın önüne geçmiş (başka koldan da olabilir): onun yeniden
        // denemesi gereksiz. Bunu bilmeyen kol eskiden "boşluk" sanıp taşkın başlatıyordu.
        bool ahead = e != NULL && is_geo(p) && e->best_d10 != 0xFFFF && tx_d10 != 0xFFFF &&
                     (uint32_t)e->best_d10 + 2 < tx_d10;
        seen_note_copy(p, p->tx_lat, p->tx_lon);
        // "Aldım" yalnız paketi yayandan İLERİYE taşıdıysam (ya da hedef bensem) doğru.
        // Daha önceki bir atlamada aktarmışsam ben geride kaldım: onay verirsem yayan
        // yeniden denemeyi bırakır ve paket yolda ölür.
        if ((p->flags & FLAG_RETX) && e != NULL && e->handled && e->my_hop > p->hop_count) {
            ESP_LOGI(TAG, "  -> tekrar yayin, zaten aldim: ATLAMA-ONAY yollaniyor");
            send_hopack(p);
        } else if ((p->flags & FLAG_RETX) && ahead) {
            ESP_LOGI(TAG, "  -> tekrar yayin, paket yayandan ileride duyuldu: ATLAMA-ONAY yollaniyor");
            send_hopack(p);
        } else if ((p->flags & FLAG_RETX) && e != NULL && e->handled) {
            ESP_LOGI(TAG, "  -> tekrar yayin ama ben gerideyim (atlama %d <= %d): onay vermiyorum",
                     e->my_hop, p->hop_count);
        } else if ((p->flags & FLAG_RETX) && e != NULL && !e->suppressed && !for_me && is_geo(p) &&
                   txq_find_same(p) == NULL) {
            // İlk yayında dilim dışındaydım; yayan kart kimseyi duymamış, alanı genişletti
            ESP_LOGI(TAG, "  -> tekrar yayin, ilk seferde dilim disindaydim: aday oluyorum");
            relay_packet(p, rssi);
        } else {
            ESP_LOGI(TAG, "  -> daha once goruldu, atildi");
        }
        return;
    }

    seen_note_copy(p, p->tx_lat, p->tx_lon);

    // ---- 3. Hedef kart ben miyim? ----
    if (for_me) {
        seen_mark_relayed(p, 255);                  // hedef benim: her tekrara onay veririm
        // Cevapların cevabı yok: son atlamayı kısa onayla kapat (yoksa yayan boşuna tekrarlar).
        // Mesaj ve MOVED'de cevabın kendisi (ACK/STORED/MOVED_ACK) onay yerine geçer.
        if (p->type == MSG_TYPE_ACK || p->type == MSG_TYPE_STORED || p->type == MSG_TYPE_MOVED_ACK ||
            p->type == MSG_TYPE_DIR_RESULT || p->type == MSG_TYPE_INTRO) {
            send_hopack(p);
        }
        deliver_local(p);
        return;
    }

    // ---- 4. Aracıyım ----
    relay_packet(p, rssi);
}

// Süresi dolan bekleyen mesajlar: önce bir kez şeritli taşkınla yeniden dene, olmazsa TIMEOUT
static void pending_service(void)
{
    int64_t now = esp_timer_get_time();
    for (int i = 0; i < PENDING_SIZE; i++) {
        pending_t *pd = &s_pending[i];
        if (!pd->used || now < pd->deadline_us) {
            continue;
        }
        if (!pd->flood_retried && txq_has_space()) {
            // Coğrafi yol tutmadı (ölü bölge, engel, kayıp). Aynı paketi yeni bacak numarasıyla
            // taşkın olarak yolla: yolda eski kopyayı görenler de aktarsın. Kaynak ve hedef
            // konumu bilindiği için taşkın şeritle sınırlı kalır.
            mesh_packet_t r = pd->p;
            r.flags    = (uint8_t)((r.flags | FLAG_FLOOD) & ~FLAG_RETX);
            r.leg       = (uint8_t)((r.leg & 0xF0) | ((r.leg + 1) & 0x0F));
            r.hop_count = 0;
            memset(r.relay_id, 0, ID_LEN);
            pd->p             = r;
            pd->flood_retried = true;
            // Taşkın genelde bir engelin (boşluğun) etrafından dolanmak için yapılıyor: gerçek yol
            // düz çizgiden çok daha uzun olabilir. Simülasyonda düz çizgiye göre süre yetmiyor,
            // mesaj ulaştığı halde TIMEOUT dönüyordu: yedek denemeye iki kat süre.
            int wait_ms = 2 * e2e_timeout_ms(&r);
            if (wait_ms > E2E_MAX_MS) wait_ms = E2E_MAX_MS;
            pd->deadline_us   = now + wait_ms * 1000LL;
            txq_push(&r, 0);
            ESP_LOGW(TAG, "%s #%04X icin cevap yok: %s ile yeniden deneniyor", type_name(r.type), pd->msg_id,
                     has_corridor(&r) ? "seritli tasma" : "tasma");
            char l2[24];
            snprintf(l2, sizeof(l2), "#%04X", pd->msg_id);
            display_show("CEVAP YOK", l2, has_corridor(&r) ? "seritli tasma ile" : "tasma ile",
                         "yeniden deneniyor");
            continue;
        }

        pd->used = false;
        phone_t *ph = phone_by_user(pd->user);
        if (pd->p.type == MSG_TYPE_MOVED) {
            // Eski kart cevap vermedi: telefon o kartı listesinde tutar, sonra yeniden dener
            char card12[16], line[48];
            id_hex12(pd->p.dest_id, card12, sizeof(card12));
            snprintf(line, sizeof(line), "MOVEFAIL %s\n", card12);
            if (ph != NULL) ble_send_to(ph, line);
            ESP_LOGW(TAG, "TASINDI #%04X icin eski kart cevap vermedi", pd->msg_id);
            continue;
        }
        mesh_packet_t t = {0};
        t.msg_id = pd->msg_id;
        if (ph != NULL && send_status_line(ph, INBOX_TIMEOUT, &t)) {
            // telefona yazıldı
        } else if (binding_find(pd->user) != NULL) {
            // gönderen kişi başka karta taşındı; yerel TIMEOUT bildirimi taşınmaz
        } else {
            inbox_put(pd->user, INBOX_TIMEOUT, &t);
        }
        ESP_LOGW(TAG, "Mesaj #%04X icin cevap gelmedi", pd->msg_id);
    }
}

// =====================================================================
// ANA PROGRAM
// =====================================================================

void app_main(void)
{
    ekran_baslat();

    // Kalıcı bellek: BLE de kullanıyor, kartın konumu ve menzil de burada
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        nvs_flash_erase();
        nvs_flash_init();
    }
    settings_load();
    psa_crypto_init();                              // SHA-256 için
    if (!s_claimed) {
        new_setup_code();                           // ekranda gösterilecek kurulum kodu
    }
    dir_load();
    store_load();

    // BOOT düğmesi: basılı tutunca şifre sıfırlanır (iç direnç yukarı çeker, basınca 0)
    gpio_config_t btn = {
        .pin_bit_mask = 1ULL << RESET_BUTTON_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
    };
    gpio_config(&btn);

    // Kart kimliği: MAC adresinin tamamı (6 bayt)
    esp_read_mac(s_my_id, ESP_MAC_WIFI_STA);
    char short_id[8];
    id_short(s_my_id, short_id, sizeof(short_id));
    id_full(s_my_id, s_full_id, sizeof(s_full_id));
    snprintf(s_my_name, sizeof(s_my_name), "ESP-%s", short_id);
    char lat[16], lon[16];
    udeg_to_str(s_my_lat, lat, sizeof(lat));
    udeg_to_str(s_my_lon, lon, sizeof(lon));
    ESP_LOGW(TAG, "  -> MAC (kart kimligi): %s, konum: %s %s, menzil: %" PRIu32 " m, paket<=%d bayt",
             s_full_id, lat, lon, s_range_m, (int)sizeof(mesh_packet_t));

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
        if (length == (int)sizeof(hop_ack_t) && rx_buffer[0] == PROTO_VERSION &&
            rx_buffer[1] == MSG_TYPE_HOPACK) {
            // Kısa atlama onayı (aktarılmaz). Sanal menzil burada da geçerli.
            hop_ack_t a;
            memcpy(&a, rx_buffer, sizeof(a));
            if (!(s_range_m > 0 && my_loc_known() && loc_known(a.tx_lat, a.tx_lon) &&
                  dist_m(s_my_lat, s_my_lon, a.tx_lat, a.tx_lon) > (float)s_range_m)) {
                neigh_heard(a.tx_lat, a.tx_lon);
                hopack_heard(&a);
            }
        } else if (length >= PACKET_MIN_LEN && length <= (int)sizeof(mesh_packet_t) &&
            rx_buffer[0] == PROTO_VERSION && rx_buffer[1] != MSG_TYPE_HOPACK) {
            // Değişken boy: gelmeyen (boş) metin kısmı sıfır kalır
            mesh_packet_t p;
            memset(&p, 0, sizeof(p));
            memcpy(&p, rx_buffer, length);
            p.name[sizeof(p.name) - 1] = '\0';      // havadan gelen metin '\0' ile bitmeyebilir
            p.text[sizeof(p.text) - 1] = '\0';
            handle_packet(&p, rssi);
        } else if (length == -1) {
            ESP_LOGW(TAG, "RX CRC hatasi (bozuk paket)");
        } else if (length > 0) {
            ESP_LOGW(TAG, "RX bizim olmayan paket: %d bayt, surum %d", length, rx_buffer[0]);
        }

        // ---- 2. Telefonlardan olay / komut var mı? ----
        process_ble_events();

        // ---- 3. Sonucu gecikmiş mesajlar (yeniden dene ya da TIMEOUT) ----
        pending_service();

        // ---- 4. Onayı duyulmayan yayınlarımı yeniden yay (örtük onay) ----
        hopwait_service();

        // ---- 5. Taşınan kişilerin bekleyen kayıtlarını yeni kartlarına aktar ----
        inbox_forward_moved();

        // ---- 6. Sırada bekleyen paket varsa ve kanal boşsa gönder ----
        txq_service();

        // ---- 7. Rehber kayıtlarını kalıcı belleğe yaz, BOOT düğmesine bak ----
        dir_save_service();
        store_save_service();
        reset_button_service();

        vTaskDelay(pdMS_TO_TICKS(10));
    }
}
