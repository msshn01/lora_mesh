/* Simülatör: firmware'in kullandığı ESP-IDF / FreeRTOS / NimBLE arayüzlerinin sahteleri.
 * Firmware kodu (blink_example_main.c) HİÇ DEĞİŞTİRİLMEDEN bilgisayarda derlenir.
 * Fonksiyonların gövdeleri sim.c içinde; her kart ayrı bir kopya (dylib) olarak yüklenir.
 */
#pragma once
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>

// ---------------- sdkconfig ----------------
#define CONFIG_BT_NIMBLE_MAX_CONNECTIONS 4

// ---------------- temel ----------------
typedef int esp_err_t;
#define ESP_OK 0
#define ESP_FAIL -1
#define ESP_ERR_NVS_NO_FREE_PAGES 0x110d
#define ESP_ERR_NVS_NEW_VERSION_FOUND 0x1110
#define ESP_ERR_NVS_NOT_FOUND 0x1102
#define ESP_ERROR_CHECK(x) do { (void)(x); } while (0)
#define WORD_ALIGNED_ATTR __attribute__((aligned(4)))

// ---------------- log ----------------
void sim_log(char level, const char *tag, const char *fmt, ...) __attribute__((format(printf, 3, 4)));
#define ESP_LOGI(tag, fmt, ...) sim_log('I', tag, fmt, ##__VA_ARGS__)
#define ESP_LOGW(tag, fmt, ...) sim_log('W', tag, fmt, ##__VA_ARGS__)
#define ESP_LOGE(tag, fmt, ...) sim_log('E', tag, fmt, ##__VA_ARGS__)

// ---------------- zaman / rastgele / MAC ----------------
int64_t esp_timer_get_time(void);
uint32_t esp_random(void);
void esp_fill_random(void *buf, size_t len);
#define ESP_MAC_WIFI_STA 0
esp_err_t esp_read_mac(uint8_t *mac, int type);

// ---------------- FreeRTOS ----------------
typedef uint32_t TickType_t;
#define pdMS_TO_TICKS(ms) ((TickType_t)(ms))
#define pdTRUE 1
#define pdFALSE 0
void vTaskDelay(TickType_t ticks);
typedef struct sim_queue *QueueHandle_t;
QueueHandle_t xQueueCreate(int len, int item_size);
int xQueueSend(QueueHandle_t q, const void *item, TickType_t wait);
int xQueueReceive(QueueHandle_t q, void *item, TickType_t wait);

// ---------------- GPIO ----------------
#define GPIO_MODE_INPUT 1
#define GPIO_MODE_OUTPUT 2
#define GPIO_PULLUP_ENABLE 1
typedef struct { uint64_t pin_bit_mask; int mode; int pull_up_en; int pull_down_en; int intr_type; } gpio_config_t;
esp_err_t gpio_config(const gpio_config_t *c);
esp_err_t gpio_reset_pin(int pin);
esp_err_t gpio_set_direction(int pin, int mode);
esp_err_t gpio_set_level(int pin, int level);
int gpio_get_level(int pin);

// ---------------- SPI ----------------
#define SPI2_HOST 1
#define SPI_DMA_CH_AUTO 3
#define SPI_TRANS_USE_RXDATA (1 << 2)
#define SPI_TRANS_USE_TXDATA (1 << 3)
typedef struct sim_spi *spi_device_handle_t;
typedef struct { int mosi_io_num, miso_io_num, sclk_io_num, quadwp_io_num, quadhd_io_num; } spi_bus_config_t;
typedef struct { int clock_speed_hz, mode, spics_io_num, queue_size; } spi_device_interface_config_t;
typedef struct {
    uint32_t flags;
    size_t length;
    const void *tx_buffer;
    void *rx_buffer;
    uint8_t tx_data[4];
    uint8_t rx_data[4];
} spi_transaction_t;
esp_err_t spi_bus_initialize(int host, const spi_bus_config_t *c, int dma);
esp_err_t spi_bus_add_device(int host, const spi_device_interface_config_t *c, spi_device_handle_t *h);
esp_err_t spi_device_polling_transmit(spi_device_handle_t h, spi_transaction_t *t);

// ---------------- I2C + ekran ----------------
#define I2C_NUM_0 0
#define I2C_CLK_SRC_DEFAULT 0
typedef struct sim_i2c *i2c_master_bus_handle_t;
typedef struct {
    int i2c_port, sda_io_num, scl_io_num, clk_source, glitch_ignore_cnt;
    struct { int enable_internal_pullup; } flags;
} i2c_master_bus_config_t;
esp_err_t i2c_new_master_bus(const i2c_master_bus_config_t *c, i2c_master_bus_handle_t *h);
#define SSD1306_I2C 0
typedef struct sim_ssd *ssd1306_handle_t;
typedef struct {
    int bus, width, height;
    struct { struct { int port, addr, rst_gpio; } i2c; } iface;
} ssd1306_config_t;
esp_err_t ssd1306_new_i2c(const ssd1306_config_t *c, ssd1306_handle_t *h);
void ssd1306_clear(ssd1306_handle_t h);
void ssd1306_draw_text(ssd1306_handle_t h, int x, int y, const char *text, bool on);
void ssd1306_display(ssd1306_handle_t h);

// ---------------- NVS ----------------
typedef uint32_t nvs_handle_t;
#define NVS_READONLY 0
#define NVS_READWRITE 1
esp_err_t nvs_flash_init(void);
esp_err_t nvs_flash_erase(void);
esp_err_t nvs_open(const char *ns, int mode, nvs_handle_t *h);
void nvs_close(nvs_handle_t h);
esp_err_t nvs_commit(nvs_handle_t h);
esp_err_t nvs_get_i32(nvs_handle_t h, const char *k, int32_t *v);
esp_err_t nvs_get_u32(nvs_handle_t h, const char *k, uint32_t *v);
esp_err_t nvs_get_blob(nvs_handle_t h, const char *k, void *v, size_t *len);
esp_err_t nvs_get_str(nvs_handle_t h, const char *k, char *v, size_t *len);
esp_err_t nvs_set_i32(nvs_handle_t h, const char *k, int32_t v);
esp_err_t nvs_set_u32(nvs_handle_t h, const char *k, uint32_t v);
esp_err_t nvs_set_blob(nvs_handle_t h, const char *k, const void *v, size_t len);
esp_err_t nvs_set_str(nvs_handle_t h, const char *k, const char *v);
esp_err_t nvs_erase_key(nvs_handle_t h, const char *k);

// ---------------- PSA (SHA-256) ----------------
typedef int psa_status_t;
typedef uint32_t psa_algorithm_t;
#define PSA_ALG_SHA_256 0x02000009
typedef struct { uint8_t ctx[128]; int started; } psa_hash_operation_t;
#define PSA_HASH_OPERATION_INIT {{0}, 0}
psa_status_t psa_crypto_init(void);
psa_status_t psa_hash_setup(psa_hash_operation_t *op, psa_algorithm_t alg);
psa_status_t psa_hash_update(psa_hash_operation_t *op, const uint8_t *in, size_t len);
psa_status_t psa_hash_finish(psa_hash_operation_t *op, uint8_t *out, size_t size, size_t *len);

// ---------------- NimBLE ----------------
typedef struct { uint8_t type; } ble_uuid_t;
typedef struct { ble_uuid_t u; uint8_t value[16]; } ble_uuid128_t;
#define BLE_UUID128_INIT(...) { .u = { .type = 128 }, .value = { __VA_ARGS__ } }

struct os_mbuf { uint16_t len; uint8_t data[600]; };
struct os_mbuf *ble_hs_mbuf_from_flat(const void *buf, uint16_t len);
int ble_hs_mbuf_to_flat(const struct os_mbuf *om, void *flat, uint16_t max_len, uint16_t *out_len);

#define BLE_GATT_ACCESS_OP_READ_CHR 0
#define BLE_GATT_ACCESS_OP_WRITE_CHR 1
#define BLE_ATT_ERR_UNLIKELY 0x0e
struct ble_gatt_access_ctxt { uint8_t op; struct os_mbuf *om; };
typedef int ble_gatt_access_fn(uint16_t conn_handle, uint16_t attr_handle, struct ble_gatt_access_ctxt *ctxt, void *arg);
struct ble_gatt_chr_def {
    const ble_uuid_t *uuid;
    ble_gatt_access_fn *access_cb;
    void *arg;
    uint16_t flags;
    uint16_t *val_handle;
};
struct ble_gatt_svc_def {
    uint8_t type;
    const ble_uuid_t *uuid;
    const struct ble_gatt_chr_def *characteristics;
};
#define BLE_GATT_SVC_TYPE_PRIMARY 1
#define BLE_GATT_CHR_F_WRITE 0x0008
#define BLE_GATT_CHR_F_WRITE_NO_RSP 0x0004
#define BLE_GATT_CHR_F_NOTIFY 0x0010

#define BLE_GAP_EVENT_CONNECT 0
#define BLE_GAP_EVENT_DISCONNECT 1
#define BLE_GAP_EVENT_ADV_COMPLETE 9
#define BLE_GAP_EVENT_SUBSCRIBE 14
struct ble_gap_event {
    uint8_t type;
    union {
        struct { int status; uint16_t conn_handle; } connect;
        struct { int reason; struct { uint16_t conn_handle; } conn; } disconnect;
        struct { uint16_t conn_handle; uint16_t attr_handle; uint8_t cur_notify; } subscribe;
    };
};
typedef int ble_gap_event_fn(struct ble_gap_event *event, void *arg);

#define BLE_HS_ADV_F_DISC_GEN 0x02
#define BLE_HS_ADV_F_BREDR_UNSUP 0x04
struct ble_hs_adv_fields {
    uint8_t flags;
    const uint8_t *name;
    uint8_t name_len;
    unsigned name_is_complete : 1;
    const uint8_t *mfg_data;
    uint8_t mfg_data_len;
};
#define BLE_GAP_CONN_MODE_UND 2
#define BLE_GAP_DISC_MODE_GEN 2
struct ble_gap_adv_params { uint8_t conn_mode, disc_mode; };
#define BLE_HS_FOREVER INT32_MAX
#define BLE_ERR_REM_USER_CONN_TERM 0x13

struct ble_hs_cfg_t { void (*sync_cb)(void); };
extern struct ble_hs_cfg_t ble_hs_cfg;

int ble_gatts_notify_custom(uint16_t conn, uint16_t handle, struct os_mbuf *om);
int ble_gap_adv_set_fields(const struct ble_hs_adv_fields *f);
int ble_gap_adv_start(uint8_t own_addr_type, const void *direct, int32_t duration,
                      const struct ble_gap_adv_params *p, ble_gap_event_fn *cb, void *arg);
int ble_gap_terminate(uint16_t conn, uint8_t reason);
int ble_hs_util_ensure_addr(int prefer_random);
int ble_hs_id_infer_auto(int privacy, uint8_t *out);
void nimble_port_run(void);
void nimble_port_freertos_deinit(void);
esp_err_t nimble_port_init(void);
void nimble_port_freertos_init(void (*task)(void *));
void ble_svc_gap_init(void);
void ble_svc_gatt_init(void);
int ble_gatts_count_cfg(const struct ble_gatt_svc_def *defs);
int ble_gatts_add_svcs(const struct ble_gatt_svc_def *defs);
int ble_svc_gap_device_name_set(const char *name);
