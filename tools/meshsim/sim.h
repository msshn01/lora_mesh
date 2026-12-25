#pragma once
#include "include/sim_esp.h"
#include <pthread.h>
#include <sys/stat.h>

#define SIM_MAX_NODES 700
#define SIM_MAX_PHONES 64
#define SIM_MAX_LINES 400
#define SIM_MAX_KV 24

typedef struct {
    char key[16];
    char type;
    size_t len;
    uint8_t data[8192];
} simkv_t;

typedef struct simnode {
    int idx;
    double x, y;                 // metre (sanal düzlem)
    int32_t lat, lon;            // mikro-derece
    bool alive, started;
    int gen;                     // kaç kez yeniden başlatıldı (eski iş parçacığı uyusun)
    uint8_t mac[6];
    uint64_t rng;
    int gpio0;                   // BOOT düğmesi (1 = bırakılmış)

    // iş parçacığı
    pthread_t th;
    pthread_cond_t cv;
    int64_t wake_us;
    void *lib;
    void (*app_main)(void);
    FILE *log;
    int log_errors;

    // radyo
    uint8_t regs[128];
    uint8_t fifo[256];
    uint8_t fifo_ptr;
    uint8_t irq;
    uint8_t mode;
    int rx_len;
    int64_t tx_end;

    // BLE
    ble_gap_event_fn *gap_cb;
    ble_gatt_access_fn *access_cb;

    // ekran (5 satır)
    char disp[5][32];

    // NVS
    simkv_t kv[SIM_MAX_KV];
    int kv_count;
    long nvs_writes, nvs_bytes;

    // istatistik
    long stat_tx, stat_rx, stat_collisions, stat_halfduplex_loss, stat_random_loss, stat_overrun;
    long stat_cad, stat_cad_busy, stat_bleq_drop;
    int64_t stat_airtime_us;
} simnode_t;

typedef struct {
    char label[24];
    char user[9];
    char nick[16];
    int node;
    uint16_t conn;
    bool connected;
    int terminated_by_card;
    char partial[600];
    int partial_len;
    char lines[SIM_MAX_LINES][200];
    int64_t line_us[SIM_MAX_LINES];
    int nlines;
} simphone_t;

extern simnode_t g_nodes[SIM_MAX_NODES];
extern int g_node_count;
extern simphone_t g_phones[SIM_MAX_PHONES];
extern int g_phone_count;
extern int64_t g_now_us;
extern double g_range_m;
extern double g_loss;
extern int g_verbose;
extern int g_errors;

void sim_init(const char *dylib, uint64_t seed);
simnode_t *sim_add_node(double x, double y, bool with_location);
void sim_start_nodes(void);
void sim_kill(simnode_t *n);
void sim_reboot(simnode_t *n);
void sim_trace_event(const char *kind, int node, const char *text);
extern FILE *g_trace;
void sim_run_until(int64_t T);
void sim_run_for(double sec);
double sim_dist(const simnode_t *a, const simnode_t *b);
double sim_rand01(void);
void sim_nvs_set(simnode_t *n, const char *k, const void *v, size_t len, char type);
void sim_sha256(const void *a, size_t alen, const void *b, size_t blen, uint8_t out[32]);

simphone_t *sim_phone(const char *label, const char *user_hex, const char *nick);
void sim_phone_connect(simphone_t *p, simnode_t *n, bool hello);
int sim_phone_write(simphone_t *p, const char *line);
void sim_phone_disconnect(simphone_t *p);
int sim_phone_find(const simphone_t *p, int since, const char *needle);
int sim_phone_count(const simphone_t *p, int since, const char *needle);
int sim_wait_line(const simphone_t *p, int since, const char *needle, double timeout_s);
void sim_card_hex(const simnode_t *n, char out[13]);
void sim_loc_str(const simnode_t *n, char *out, int size);
void sim_flush_logs(void);
long sim_total_tx(void);
