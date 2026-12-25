/* meshsim senaryoları. Her senaryo ayrı süreçte çalışır: ./meshsim <senaryo> [tohum]
 * Çıkış kodu 0 = geçti. Kart günlükleri build/logs/nodeNN.log içinde.
 */
#include "sim.h"
#include <math.h>
#include <stdarg.h>
#include <stdlib.h>
#include <unistd.h>

static int g_fail;
static void place_random(int N, double K);
static double g_load_gap = 1.0;   // yük senaryosunda mesajlar arası ortalama süre (sn)
#define CHECK(cond, ...) do { if (cond) { printf("  ok   " __VA_ARGS__); printf("\n"); } \
                              else { printf("  FAIL " __VA_ARGS__); printf("\n"); g_fail++; } } while (0)

static void card(const simnode_t *n, char *out) { sim_card_hex(n, out); }

// SEND satırı: hedef kart + kişi + kart konumu
static int send_msg(simphone_t *from, const simnode_t *to_card, const simphone_t *to, const char *text)
{
    char c[13], loc[40], line[256];
    card(to_card, c);
    sim_loc_str(to_card, loc, sizeof(loc));
    snprintf(line, sizeof(line), "SEND %s %s %s %s", c, to->user, loc, text);
    int since = from->nlines;
    sim_phone_write(from, line);
    return since;
}

static unsigned msg_no(const simphone_t *p, int line)
{
    unsigned no = 0;
    sscanf(p->lines[line], "SENT %x", &no);
    return no;
}

static void line_topology(int n, double spacing)
{
    for (int i = 0; i < n; i++) sim_add_node(i * spacing, 0, true);
}

static void stats(const char *title)
{
    long tx = 0, col = 0, hd = 0, rl = 0, ov = 0, bq = 0;
    for (int i = 0; i < g_node_count; i++) {
        simnode_t *n = &g_nodes[i];
        tx += n->stat_tx; col += n->stat_collisions; hd += n->stat_halfduplex_loss;
        rl += n->stat_random_loss; ov += n->stat_overrun; bq += n->stat_bleq_drop;
    }
    printf("  [%s] yayin=%ld carpisma=%ld yari-cift-yon=%ld rastgele-kayip=%ld ustune-yazma=%ld bleq-dusen=%ld\n",
           title, tx, col, hd, rl, ov, bq);
}

static int log_errors(void)
{
    int e = 0;
    for (int i = 0; i < g_node_count; i++) e += g_nodes[i].log_errors;
    return e;
}

// ---------------------------------------------------------------- 1. hat üzerinde coğrafi mesaj
static void sc_line(void)
{
    line_topology(6, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(1);
    CHECK(sim_phone_find(a, 0, "ID ") >= 0, "Mehmet kartindan ID aldi");
    long tx0 = sim_total_tx();
    int s = send_msg(a, &g_nodes[5], b, "merhaba ayse");
    int sent = sim_wait_line(a, s, "SENT", 1);
    CHECK(sent >= 0, "SENT geldi");
    int ack = sim_wait_line(a, s, "ACK ", 60);
    CHECK(ack >= 0, "ACK geldi (%.1f sn)", ack >= 0 ? (a->line_us[ack] - a->line_us[sent]) / 1e6 : -1);
    CHECK(sim_phone_find(b, 0, "MSG ") >= 0 && strstr(b->lines[sim_phone_find(b, 0, "MSG ")], "merhaba ayse"),
          "Ayse mesaji aldi");
    sim_run_for(20);
    long used = sim_total_tx() - tx0;
    printf("  bilgi: 5 atlamalik yol icin toplam yayin = %ld (ideal ~ 5 mesaj + 5 ack + 2 hopack)\n", used);
    CHECK(used <= 20, "yayin sayisi makul (%ld <= 20)", used);
    CHECK(sim_phone_count(a, 0, "TIMEOUT") == 0, "TIMEOUT yok");
    CHECK(sim_phone_count(b, 0, "MSG ") == 1, "Ayse mesaji bir kez aldi");
    stats("hat");
}

// ---------------------------------------------------------------- 2. alıcı yokken saklama
static void sc_store(void)
{
    line_topology(4, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_run_for(1);
    int s = send_msg(a, &g_nodes[3], b, "yokken geldi");
    CHECK(sim_wait_line(a, s, "STORED", 60) >= 0, "STORED geldi");
    sim_run_for(10);
    sim_phone_connect(b, &g_nodes[3], true);
    CHECK(sim_wait_line(b, 0, "MSG ", 5) >= 0, "Ayse baglaninca saklanan mesaji aldi");
    // saklanmis mesajin teslimi gondericiye ACK olarak gider mi?
    int ack = sim_wait_line(a, s, "ACK ", 60);
    printf("  bilgi: saklanan mesaj teslim edilince gondericiye ACK %s\n", ack >= 0 ? "gitti" : "GITMEDI");
    stats("saklama");
}

// ---------------------------------------------------------------- 3. taşınma: eski karta gelen mesaj yeni karta
static void sc_move(void)
{
    line_topology(6, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(1);
    // Ayşe 5 -> 2 kartına taşınıyor
    sim_phone_disconnect(b);
    sim_run_for(1);
    sim_phone_connect(b, &g_nodes[2], true);
    sim_run_for(0.5);
    char c5[13], loc5[40], line[128];
    card(&g_nodes[5], c5);
    sim_loc_str(&g_nodes[5], loc5, sizeof(loc5));
    snprintf(line, sizeof(line), "PREV %s %s", c5, loc5);
    int sp = b->nlines;
    sim_phone_write(b, line);
    char moved[40];
    snprintf(moved, sizeof(moved), "MOVED %s", c5);
    CHECK(sim_wait_line(b, sp, moved, 60) >= 0, "eski kart tasinmayi onayladi (MOVED)");
    // Mehmet eski rehberle (kart 5) yazıyor
    int s = send_msg(a, &g_nodes[5], b, "eski karta yazdim");
    int ack = sim_wait_line(a, s, "ACK ", 90);
    CHECK(ack >= 0, "ACK geldi");
    char c2[13];
    card(&g_nodes[2], c2);
    CHECK(ack >= 0 && strstr(a->lines[ack], c2) != NULL, "ACK yeni karti (2) bildiriyor");
    CHECK(sim_phone_find(b, 0, "eski karta yazdim") >= 0, "Ayse yeni kartta mesaji aldi");
    CHECK(sim_phone_count(a, s, "TIMEOUT") == 0, "TIMEOUT yok");
    // İkinci mesaj doğrudan yeni karta
    long tx0 = sim_total_tx();
    s = send_msg(a, &g_nodes[2], b, "yeni karta");
    CHECK(sim_wait_line(a, s, "ACK ", 60) >= 0, "ikinci mesaj dogrudan yeni karta ulasti");
    sim_run_for(10);
    printf("  bilgi: ikinci mesaj yayin=%ld\n", sim_total_tx() - tx0);
    stats("tasinma");
}

// ---------------------------------------------------------------- 4. taşınınca saklanan mesajlar yeni karta
static void sc_move_stored(void)
{
    line_topology(6, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(1);
    sim_phone_disconnect(b);
    sim_run_for(1);
    int s1 = send_msg(a, &g_nodes[5], b, "bir");
    CHECK(sim_wait_line(a, s1, "STORED", 60) >= 0, "1. mesaj saklandi");
    int s2 = send_msg(a, &g_nodes[5], b, "iki");
    CHECK(sim_wait_line(a, s2, "STORED", 60) >= 0, "2. mesaj saklandi");
    sim_phone_connect(b, &g_nodes[2], true);
    sim_run_for(0.5);
    char c5[13], loc5[40], line[128];
    card(&g_nodes[5], c5);
    sim_loc_str(&g_nodes[5], loc5, sizeof(loc5));
    snprintf(line, sizeof(line), "PREV %s %s", c5, loc5);
    sim_phone_write(b, line);
    sim_run_for(90);
    CHECK(sim_phone_find(b, 0, "|bir") >= 0, "saklanan 1. mesaj yeni karta geldi");
    CHECK(sim_phone_find(b, 0, "|iki") >= 0, "saklanan 2. mesaj yeni karta geldi");
    CHECK(sim_phone_count(b, 0, "|bir") == 1 && sim_phone_count(b, 0, "|iki") == 1, "kopya yok");
    printf("  bilgi: gondericiye sonra gelen ACK sayisi = %d\n", sim_phone_count(a, s2, "ACK "));
    stats("tasinma+saklama");
}

// ---------------------------------------------------------------- 4b. kart yeniden başlar
// Saklanan mesaj ve taşınma kaydı kalıcı bellekte: kart kapanıp açılınca kaybolmamalı.
static void sc_reboot(void)
{
    line_topology(6, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(1);
    sim_phone_disconnect(b);
    sim_run_for(1);
    int s1 = send_msg(a, &g_nodes[5], b, "kapanmadan once");
    CHECK(sim_wait_line(a, s1, "STORED", 60) >= 0, "mesaj B'nin kartinda saklandi");
    sim_run_for(35);                                  // kalıcı belleğe yazılsın (30 sn)
    sim_reboot(&g_nodes[5]);
    sim_run_for(5);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(5);
    CHECK(sim_phone_find(b, 0, "|kapanmadan once") >= 0, "kart yeniden basladiktan sonra saklanan mesaj teslim edildi");
    CHECK(sim_wait_line(a, s1, "ACK ", 60) >= 0, "gondericiye ACK geldi");

    // Taşınma kaydı da kalıcı: B, 2. karta taşınır, eski kart (5) yeniden başlar,
    // gönderen hâlâ eski karta yollar: mesaj yine yeni karta yönlendirilmeli.
    sim_phone_disconnect(b);
    sim_run_for(1);
    sim_phone_connect(b, &g_nodes[2], true);
    sim_run_for(0.5);
    char c5[13], loc5[40], line[128];
    card(&g_nodes[5], c5);
    sim_loc_str(&g_nodes[5], loc5, sizeof(loc5));
    snprintf(line, sizeof(line), "PREV %s %s", c5, loc5);
    int pv = b->nlines;
    sim_phone_write(b, line);
    CHECK(sim_wait_line(b, pv, "MOVED ", 60) >= 0, "eski kart tasinmayi onayladi");
    sim_run_for(35);
    sim_reboot(&g_nodes[5]);
    sim_run_for(5);
    int s2 = send_msg(a, &g_nodes[5], b, "eski karta gitti");
    sim_run_for(60);
    CHECK(sim_phone_find(b, 0, "|eski karta gitti") >= 0, "yeniden baslayan eski kart mesaji yeni karta yonlendirdi");
    CHECK(sim_wait_line(a, s2, "ACK ", 30) >= 0, "gondericiye ACK geldi");
    stats("yeniden baslatma");
}

// ---------------------------------------------------------------- 5. ölü kart: hedef kapalı
static void sc_timeout(void)
{
    line_topology(4, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_run_for(1);
    sim_kill(&g_nodes[3]);
    long tx0 = sim_total_tx();
    int s = send_msg(a, &g_nodes[3], b, "kimse yok");
    int t = sim_wait_line(a, s, "TIMEOUT", 400);
    CHECK(t >= 0, "TIMEOUT geldi (%.0f sn)", t >= 0 ? (a->line_us[t] - a->line_us[s]) / 1e6 : -1);
    printf("  bilgi: ulasilamayan hedef icin harcanan yayin=%ld\n", sim_total_tx() - tx0);
    stats("olu hedef");
}

// ---------------------------------------------------------------- 6. ara kart ölünce alternatif yol (2 sıra)
static void sc_detour(void)
{
    for (int i = 0; i < 6; i++) {
        sim_add_node(i * 450, 0, true);
        sim_add_node(i * 450, 400, true);
    }
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[10], true);
    sim_run_for(1);
    sim_kill(&g_nodes[4]);   // alt sıradaki 3. kart
    sim_kill(&g_nodes[6]);   // alt sıradaki 4. kart
    int s = send_msg(a, &g_nodes[10], b, "dolanarak");
    int ack = sim_wait_line(a, s, "ACK ", 120);
    CHECK(ack >= 0, "olu kartlara ragmen ACK geldi");
    CHECK(sim_phone_count(b, 0, "dolanarak") == 1, "mesaj bir kez teslim");
    stats("dolambac");
}

// ---------------------------------------------------------------- 7. rehber + tanışma
static void sc_directory(void)
{
    // Rehber noktaları Malatya kutusunun her yerine düşebilir: kutuyu kaplayan seyrek ızgara
    // (10x10 km'ye ~ 700 m aralıklı 15x15 = 225 kart çok; 1,2 km aralık + 1,3 km menzil)
    g_range_m = 1300;
    int idx = 0;
    for (int r = 0; r < 12; r++)
        for (int c = 0; c < 17; c++, idx++)
            sim_add_node(-9000 + c * 1150.0, -6500 + r * 1150.0, true);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse K");
    sim_run_for(5);
    simnode_t *na = &g_nodes[0], *nb = &g_nodes[idx - 1];
    sim_phone_connect(a, na, true);
    sim_phone_connect(b, nb, true);
    sim_run_for(1);
    int r0 = b->nlines;
    sim_phone_write(b, "DIRREG");
    CHECK(sim_wait_line(b, r0, "OK DIRREG", 2) >= 0, "rehber kaydi yola cikti");
    sim_run_for(60);
    int f0 = a->nlines;
    sim_phone_write(a, "DIRFIND Ayse K");
    // Uygulama gibi değerlendir: 45 sn içinde gelen cevaplardan herhangi birinde Ayşe var mı
    int res = sim_wait_line(a, f0, "DIRRES", 75);
    CHECK(res >= 0, "arama sonucu geldi");
    sim_run_until(a->line_us[res >= 0 ? res : 0] > 0 ? g_now_us : g_now_us);
    int64_t t_end = a->line_us[f0] + 75000000LL;
    while (g_now_us < t_end && sim_phone_find(a, f0, b->user) < 0) sim_run_for(0.5);
    int hitl = sim_phone_find(a, f0, b->user);
    CHECK(hitl >= 0, "cevaplardan birinde Ayse var: %s", hitl >= 0 ? a->lines[hitl] : "-");
    int dres = sim_phone_count(a, f0, "DIRRES");
    printf("  bilgi: gelen DIRRES satiri = %d (2 kopya noktaya soruldu)\n", dres);
    int i0 = a->nlines;
    char line[128];
    snprintf(line, sizeof(line), "INTRO %s Ayse K|ben Mehmet", b->user);
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, i0, "OK INTRO", 2) >= 0, "tanisma istegi yola cikti");
    int got = sim_wait_line(b, 0, "INTRO ", 90);
    CHECK(got >= 0, "Ayse tanisma istegini aldi");
    sim_run_for(30);
    CHECK(sim_phone_count(b, 0, "INTRO ") == 1, "istek bir kez geldi (%d)", sim_phone_count(b, 0, "INTRO "));
    // NVS kaydı rehber kartında
    int holders = 0;
    for (int i = 0; i < g_node_count; i++)
        for (int k = 0; k < g_nodes[i].kv_count; k++)
            if (strcmp(g_nodes[i].kv[k].key, "dir") == 0) holders++;
    CHECK(holders >= 1, "rehber kaydini kalici bellege yazan kart sayisi = %d", holders);
    // Silme
    int d0 = b->nlines;
    sim_phone_write(b, "DIRDEL Ayse K");
    sim_wait_line(b, d0, "OK DIRDEL", 2);
    sim_run_for(60);
    sim_run_for(6);
    int f1 = a->nlines;
    sim_phone_write(a, "DIRFIND Ayse K");
    sim_run_for(45);
    CHECK(sim_phone_find(a, f1, b->user) < 0, "silindikten sonra hicbir cevapta bulunmuyor (%d cevap)", sim_phone_count(a, f1, "DIRRES"));
    stats("rehber");
}

// ---------------------------------------------------------------- 8. yönetici
static void hexs(const uint8_t *b, int n, char *out) { for (int i = 0; i < n; i++) sprintf(out + 2 * i, "%02X", b[i]); }
static void unhex(const char *s, uint8_t *b, int n) { for (int i = 0; i < n; i++) { unsigned v; sscanf(s + 2 * i, "%2x", &v); b[i] = (uint8_t)v; } }

static void sc_admin(void)
{
    line_topology(1, 0);
    sim_start_nodes();
    simnode_t *n = &g_nodes[0];
    simphone_t *a = sim_phone("Kurucu", "C0000001", "Kurucu");
    sim_run_for(2);
    unsigned code = 0;
    for (int i = 0; i < 5; i++) {
        char *k = strstr(n->disp[i], "KODU");
        if (k) code = (unsigned)atoi(k + 4);
        if (!code && strspn(n->disp[i], "0123456789") == 6) code = (unsigned)atoi(n->disp[i]);
    }
    printf("  ekran: [%s] [%s] [%s] [%s]\n", n->disp[0], n->disp[1], n->disp[2], n->disp[3]);
    CHECK(code != 0, "ekranda kurulum kodu var (%06u)", code);
    sim_phone_connect(a, n, true);
    sim_run_for(0.5);
    int l = a->nlines;
    sim_phone_write(a, "SETLOC 38.35 38.30");
    CHECK(sim_wait_line(a, l, "ERR", 1) >= 0, "kurulmamis kartta SETLOC reddedildi: %s", a->lines[a->nlines - 1]);
    l = a->nlines;
    sim_phone_write(a, "CHAL");
    int c = sim_wait_line(a, l, "CHAL ", 1);
    char salt_hex[40] = {0}, nonce_hex[40] = {0};
    int claimed = -1;
    sscanf(a->lines[c], "CHAL %39s %39s %d", salt_hex, nonce_hex, &claimed);
    CHECK(claimed == 0, "CHAL: kurulu degil");
    uint8_t salt[16], nonce[16], hash[32], resp[32];
    unhex(salt_hex, salt, 16);
    sim_sha256(salt, 16, "Sifre123", 8, hash);
    char hh[70], line[200];
    hexs(hash, 32, hh);
    l = a->nlines;
    snprintf(line, sizeof(line), "CLAIM %06u %s", (code + 1) % 1000000, hh);
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, l, "ERR kurulum kodu yanlis", 1) >= 0, "yanlis kod reddedildi");
    l = a->nlines;
    snprintf(line, sizeof(line), "CLAIM %06u %s", code, hh);
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, l, "OK CLAIM", 1) >= 0, "dogru kodla kuruldu");
    l = a->nlines;
    sim_phone_write(a, "SETLOC 38.351 38.301");
    CHECK(sim_wait_line(a, l, "OK SETLOC", 1) >= 0, "kurucu konum ayarlayabildi");
    l = a->nlines;
    sim_phone_write(a, "SETLABEL Sanayi Camii onu");
    CHECK(sim_wait_line(a, l, "OK SETLABEL Sanayi Camii onu", 1) >= 0, "yer adi ayarlandi");
    // Başka biri bağlanır: yetkisiz
    simphone_t *x = sim_phone("Yabanci", "D0000001", "Yabanci");
    sim_phone_connect(x, n, true);
    sim_run_for(0.5);
    l = x->nlines;
    sim_phone_write(x, "SETRANGE 100");
    CHECK(sim_wait_line(x, l, "ERR yetki yok", 1) >= 0, "yabanci menzil degistiremedi");
    int id = sim_phone_find(x, 0, "ID ");
    CHECK(id >= 0 && strstr(x->lines[id], "Sanayi Camii onu") && strstr(x->lines[id], " 1 "), "ID satiri kurulu + yer adi: %s", id >= 0 ? x->lines[id] : "");
    // 5 yanlış şifre -> kilit
    for (int i = 0; i < 5; i++) {
        sim_phone_write(x, "CHAL");
        sim_run_for(0.1);
        uint8_t wrong[32] = {1};
        char wh[70];
        hexs(wrong, 32, wh);
        snprintf(line, sizeof(line), "ADMIN %s", wh);
        sim_phone_write(x, line);
        sim_run_for(0.1);
    }
    // Doğru şifre bile şimdi kilitli olmalı
    l = a->nlines;
    sim_phone_disconnect(a);
    sim_run_for(0.2);
    sim_phone_connect(a, n, true);
    sim_run_for(0.3);
    l = a->nlines;
    sim_phone_write(a, "CHAL");
    c = sim_wait_line(a, l, "CHAL ", 1);
    sscanf(a->lines[c], "CHAL %39s %39s %d", salt_hex, nonce_hex, &claimed);
    unhex(nonce_hex, nonce, 16);
    sim_sha256(nonce, 16, hash, 32, resp);
    char rh[70];
    hexs(resp, 32, rh);
    snprintf(line, sizeof(line), "ADMIN %s", rh);
    l = a->nlines;
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, l, "ERR kilitli", 1) >= 0, "5 hatadan sonra kilit: %s", a->lines[a->nlines - 1]);
    sim_run_for(301);
    l = a->nlines;
    sim_phone_write(a, "CHAL");
    c = sim_wait_line(a, l, "CHAL ", 1);
    sscanf(a->lines[c], "CHAL %39s %39s %d", salt_hex, nonce_hex, &claimed);
    unhex(nonce_hex, nonce, 16);
    sim_sha256(nonce, 16, hash, 32, resp);
    hexs(resp, 32, rh);
    snprintf(line, sizeof(line), "ADMIN %s", rh);
    l = a->nlines;
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, l, "OK ADMIN", 1) >= 0, "kilit bitince dogru sifre kabul");
    // Aynı cevabı tekrar kullanma (replay)
    l = a->nlines;
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, l, "ERR", 1) >= 0, "ayni cevap ikinci kez kabul edilmedi");
    // BOOT basılı 5 sn -> şifre sıfırlanır
    n->gpio0 = 0;
    sim_run_for(6);
    n->gpio0 = 1;
    sim_run_for(1);
    l = a->nlines;
    sim_phone_write(a, "CHAL");
    c = sim_wait_line(a, l, "CHAL ", 1);
    sscanf(a->lines[c], "CHAL %39s %39s %d", salt_hex, nonce_hex, &claimed);
    CHECK(claimed == 0, "BOOT ile sifre sifirlandi (kurulu=%d)", claimed);
    printf("  ekran: [%s] [%s] [%s]\n", n->disp[0], n->disp[1], n->disp[2]);
}

// ---------------------------------------------------------------- 9. çok kişi aynı anda (kanal yükü)
static void sc_load(void)
{
    // Rastgele yerleşim (ortalama ~12 komşu), 10 telefon, herkes sırayla mesaj atar
    g_range_m = 650;
    place_random(getenv("N") ? atoi(getenv("N")) : 40, getenv("K") ? atof(getenv("K")) : 12);
    sim_start_nodes();
    sim_run_for(3);
    simphone_t *ph[10];
    int at[10];
    for (int i = 0; i < 10; i++) {
        char u[9], nm[12];
        snprintf(u, sizeof(u), "E00000%02X", i + 1);
        snprintf(nm, sizeof(nm), "kisi%d", i);
        ph[i] = sim_phone(nm, u, nm);
        at[i] = (i * 7) % g_node_count;
        sim_phone_connect(ph[i], &g_nodes[at[i]], true);
    }
    sim_run_for(1);
    int sent = 0;
    int start_line[10];
    for (int i = 0; i < 10; i++) start_line[i] = ph[i]->nlines;
    for (int round = 0; round < 6; round++) {
        for (int i = 0; i < 10; i++) {
            int j = (i + 1 + round) % 10;
            if (j == i) continue;
            char t[32];
            snprintf(t, sizeof(t), "m%d-%d-%d", i, j, round);
            send_msg(ph[i], &g_nodes[at[j]], ph[j], t);
            sent++;
            sim_run_for(sim_rand01() * 2 * g_load_gap);
        }
    }
    sim_run_for(240);
    int acks = 0, timeouts = 0, errs = 0, delivered = 0, dup = 0;
    for (int i = 0; i < 10; i++) {
        acks += sim_phone_count(ph[i], start_line[i], "ACK ");
        timeouts += sim_phone_count(ph[i], start_line[i], "TIMEOUT");
        errs += sim_phone_count(ph[i], start_line[i], "ERR");
        for (int k = 0; k < ph[i]->nlines; k++) if (strncmp(ph[i]->lines[k], "MSG ", 4) == 0) delivered++;
    }
    for (int i = 0; i < 10; i++)
        for (int k = 0; k < ph[i]->nlines; k++) {
            char *bar = strchr(ph[i]->lines[k], '|');
            if (strncmp(ph[i]->lines[k], "MSG ", 4) || !bar) continue;
            for (int m = k + 1; m < ph[i]->nlines; m++) if (strstr(ph[i]->lines[m], bar) && !strncmp(ph[i]->lines[m], "MSG ", 4)) dup++;
        }
    printf("  gonderilen=%d teslim=%d ack=%d timeout=%d err=%d kopya=%d\n", sent, delivered, acks, timeouts, errs, dup);
    CHECK(delivered >= sent * 95 / 100, "teslim orani >= %%95 (%d/%d)", delivered, sent);
    CHECK(dup == 0, "kopya teslim yok");
    CHECK(acks + timeouts >= sent - errs, "her mesaj bir sonuc aldi (ack+timeout=%d)", acks + timeouts);
    stats("yuk");
}

// ---------------------------------------------------------------- 10. aynı kişi iki kez bağlanır
static void sc_reconnect(void)
{
    line_topology(2, 300);
    sim_start_nodes();
    simphone_t *b1 = sim_phone("Ayse-1", "B0000002", "Ayse");
    simphone_t *b2 = sim_phone("Ayse-2", "B0000002", "Ayse");
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    sim_run_for(2);
    sim_phone_connect(b1, &g_nodes[1], true);
    sim_run_for(0.3);
    sim_phone_connect(b2, &g_nodes[1], true);   // eski bağlantı düşmeden yeniden bağlandı
    sim_run_for(0.3);
    CHECK(b1->terminated_by_card == 1, "eski baglanti kart tarafindan kapatildi");
    sim_phone_connect(a, &g_nodes[0], true);
    sim_run_for(0.3);
    int s = send_msg(a, &g_nodes[1], b2, "yeni baglantiya");
    CHECK(sim_wait_line(a, s, "ACK ", 30) >= 0, "ACK");
    CHECK(sim_phone_find(b2, 0, "yeni baglantiya") >= 0, "yeni baglanti mesaji aldi");
    // 5 telefon bağlanmayı dener (sınır 4)
    for (int i = 0; i < 4; i++) {
        char u[9];
        snprintf(u, sizeof(u), "F00000%02X", i);
        simphone_t *p = sim_phone("ekstra", u, "x");
        sim_phone_connect(p, &g_nodes[1], true);
    }
    sim_run_for(0.5);
    int with_id = 0;
    for (int i = 3; i < g_phone_count; i++) if (sim_phone_find(&g_phones[i], 0, "ID ") >= 0) with_id++;
    printf("  bilgi: 4 sinirli kartta 1 + 4 ek telefondan ID alan ek telefon = %d\n", with_id);
}

// ---------------------------------------------------------------- 11. kayıplı kanal (%20)
static void sc_lossy(void)
{
    g_loss = 0.20;
    line_topology(6, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[5], true);
    sim_run_for(1);
    int ok = 0, to = 0;
    for (int k = 0; k < 20; k++) {
        char t[16];
        snprintf(t, sizeof(t), "kayip%02d", k);
        int s = send_msg(a, &g_nodes[5], b, t);
        int r = -1;
        int64_t end = g_now_us + 400000000LL;
        while (g_now_us < end) {
            sim_run_for(0.5);
            if (sim_phone_find(a, s, "ACK ") >= 0) { r = 1; break; }
            if (sim_phone_find(a, s, "TIMEOUT") >= 0) { r = 0; break; }
        }
        if (r == 1) ok++;
        else to++;
    }
    int delivered = 0, dups = 0;
    for (int k = 0; k < 20; k++) {
        char t[16];
        snprintf(t, sizeof(t), "|kayip%02d", k);
        int c = sim_phone_count(b, 0, t);
        if (c > 0) delivered++;
        if (c > 1) dups++;
    }
    printf("  20 mesaj: ack=%d timeout=%d teslim=%d kopya=%d\n", ok, to, delivered, dups);
    CHECK(delivered >= 19, "kayipli kanalda teslim >= 19/20");
    CHECK(dups == 0, "kopya teslim yok");
    CHECK(ok >= delivered - 1, "teslim edilenlerin ACK'i de geldi (ack=%d teslim=%d)", ok, delivered);
    stats("kayipli");
}

// ---------------------------------------------------------------- 12. konumsuz hedef (taşkın)
static void sc_noloc(void)
{
    line_topology(5, 500);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(2);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[4], true);
    sim_run_for(1);
    char c4[13], line[160];
    card(&g_nodes[4], c4);
    snprintf(line, sizeof(line), "SEND %s %s - - konumsuz", c4, b->user);
    int s = a->nlines;
    sim_phone_write(a, line);
    CHECK(sim_wait_line(a, s, "ACK ", 60) >= 0, "konumu bilinmeyen karta tasmayla ulasti");
    sim_run_for(20);
    stats("konumsuz");
}

// ---------------------------------------------------------------- 13. ızgarada tek mesaj (yayın sayısı)
static void sc_grid1(void)
{
    int W = getenv("W") ? atoi(getenv("W")) : 5;
    for (int r = 0; r < W; r++)
        for (int c = 0; c < W; c++) sim_add_node(c * 500.0, r * 500.0, true);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse");
    sim_run_for(3);
    int from = getenv("FROM") ? atoi(getenv("FROM")) : 0, to = getenv("TO") ? atoi(getenv("TO")) : W * W - 1;
    sim_phone_connect(a, &g_nodes[from], true);
    sim_phone_connect(b, &g_nodes[to], true);
    sim_run_for(1);
    long tx0 = sim_total_tx();
    int s = send_msg(a, &g_nodes[to], b, "izgara");
    int ack = sim_wait_line(a, s, "ACK ", 120);
    CHECK(ack >= 0, "ACK (%.1f sn)", ack >= 0 ? (a->line_us[ack] - a->line_us[s]) / 1e6 : -1);
    sim_run_for(30);
    printf("  yayin=%ld\n", sim_total_tx() - tx0);
    for (int i = 0; i < g_node_count; i++) if (g_nodes[i].stat_tx) printf("    kart %2d (%4.0f,%4.0f) tx=%ld\n", i, g_nodes[i].x, g_nodes[i].y, g_nodes[i].stat_tx);
    stats("izgara1");
}

// ---------------------------------------------------------------- 14. rastgele yerleşim: sırayla mesaj
// Ortalama komşu sayısı K olacak şekilde N kart rastgele dağılır. Bağlı çiftler arasında sırayla
// mesaj atılır; her mesaj için yayın sayısı, ideal (2 x en kısa atlama) ve süre ölçülür.
static int bfs_hops(int s, int t)
{
    int dist[SIM_MAX_NODES], q[SIM_MAX_NODES], h = 0, e = 0;
    for (int i = 0; i < g_node_count; i++) dist[i] = -1;
    dist[s] = 0; q[e++] = s;
    while (h < e) {
        int u = q[h++];
        for (int v = 0; v < g_node_count; v++)
            if (dist[v] < 0 && g_nodes[v].alive && sim_dist(&g_nodes[u], &g_nodes[v]) <= g_range_m) { dist[v] = dist[u] + 1; q[e++] = v; }
    }
    return dist[t];
}

static void place_random(int N, double K)
{
    double L = g_range_m * sqrt(N * M_PI / K);
    for (int i = 0; i < N; i++) sim_add_node(sim_rand01() * L, sim_rand01() * L, true);
    printf("  %d kart, %.0f x %.0f m, menzil %.0f m, ort. komsu ~%.0f\n", N, L, L, g_range_m, K);
}

// ---------------------------------------------------------------- masa: 3 kart yan yana, rehber
// Gerçek deneme düzeni: kartlar aynı masada, rehber noktası ise şehrin herhangi bir yerinde.
// NOLOC=1 ile kartlara konum girilmemiş hali denenir.
static void sc_dirdesk(void)
{
    bool loc = !getenv("NOLOC");
    sim_add_node(0, 0, loc);
    sim_add_node(40, 0, loc);
    sim_add_node(0, 40, loc);
    sim_start_nodes();
    simphone_t *a = sim_phone("Mehmet", "A0000001", "Mehmet");
    simphone_t *b = sim_phone("Ayse", "B0000002", "Ayse K");
    sim_run_for(3);
    sim_phone_connect(a, &g_nodes[0], true);
    sim_phone_connect(b, &g_nodes[2], true);
    sim_run_for(1);
    int r0 = b->nlines;
    sim_phone_write(b, "DIRREG");
    CHECK(sim_wait_line(b, r0, "OK DIRREG", 2) >= 0, "rehber kaydi yola cikti");
    sim_run_for(20);
    int f0 = a->nlines;
    sim_phone_write(a, "DIRFIND Ayse K");
    sim_run_for(30);
    int n = sim_phone_count(a, f0, "DIRRES");
    int hit = sim_phone_find(a, f0, b->user);
    printf("  bilgi: %d DIRRES satiri\n", n);
    for (int i = f0; i < a->nlines; i++) if (strstr(a->lines[i], "DIRRES")) printf("    %s\n", a->lines[i]);
    CHECK(hit >= 0, "aramada Ayse bulundu");
    int i0 = a->nlines;
    char line[128];
    snprintf(line, sizeof(line), "INTRO %s Ayse K|ben Mehmet", b->user);
    sim_phone_write(a, line);
    CHECK(sim_wait_line(b, 0, "INTRO ", 30) >= 0, "Ayse tanisma istegini aldi");
    (void)i0;
    stats("masa-rehber");
}

// ---------------------------------------------------------------- Malatya: 600 kartlık sunum senaryosu
// Kartlar şehir biçimli bir alana rastgele dağılır. Gerçek firmware kodu çalışır; TRACE=dosya ile
// her yayın, susan kart ve teslim olayı görsel simülasyon için yazılır (tools/meshsim/viz).
static const double MALATYA_POLY[][2] = {
    {-7000,-1500},{-5600,-3700},{-2600,-4200},{600,-3700},{3600,-2700},{6000,-600},
    {7200,1900},{6300,3800},{3600,4200},{500,3700},{-2500,3200},{-5000,2600},{-6800,900},
};
#define MALATYA_NP ((int)(sizeof(MALATYA_POLY) / sizeof(MALATYA_POLY[0])))

static bool in_malatya(double x, double y)
{
    bool in = false;
    for (int i = 0, j = MALATYA_NP - 1; i < MALATYA_NP; j = i++) {
        double xi = MALATYA_POLY[i][0], yi = MALATYA_POLY[i][1];
        double xj = MALATYA_POLY[j][0], yj = MALATYA_POLY[j][1];
        if (((yi > y) != (yj > y)) && (x < (xj - xi) * (y - yi) / (yj - yi) + xi)) in = !in;
    }
    return in;
}

static int nearest_node(double x, double y)
{
    int best = 0;
    double bd = 1e18;
    for (int i = 0; i < g_node_count; i++) {
        double dx = g_nodes[i].x - x, dy = g_nodes[i].y - y, d = dx * dx + dy * dy;
        if (d < bd) { bd = d; best = i; }
    }
    return best;
}

static void ev(const char *kind, int node, int64_t t_us, const char *fmt, ...)
{
    if (!g_trace) return;
    char buf[300];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    fprintf(g_trace, "{\"t\":%.4f,\"n\":%d,\"k\":\"%s\",\"m\":\"%s\"}\n", t_us / 1e6, node, kind, buf);
}

static void phase(const char *title, const char *desc)
{
    ev("phase", -1, g_now_us, "%s|%s", title, desc);
    printf("  -- %s\n", title);
}

// Mesaj gönder, teslim ve onayı bekle, olayları yaz. Dönüş: teslim edildi mi
static bool malatya_send(simphone_t *from, simphone_t *to, simnode_t *to_card, const char *text, bool expect_stored)
{
    int l0 = send_msg(from, to_card, to, text);
    int s = sim_wait_line(from, l0, "SENT ", 5);
    unsigned id = s >= 0 ? msg_no(from, s) : 0;
    ev("send", from->node, s >= 0 ? from->line_us[s] : g_now_us, "%04X|%s|%s|%s", id, from->nick, to->nick, text);
    if (expect_stored) {
        int st = sim_wait_line(from, l0, "STORED", 120);
        if (st >= 0) ev("stored", to_card->idx, from->line_us[st], "%04X|%s", id, to->nick);
        CHECK(st >= 0, "%s -> %s: mesaj kartta saklandi", from->nick, to->nick);
        return st >= 0;
    }
    char needle[80];
    snprintf(needle, sizeof(needle), "|%s", text);
    int r0 = 0;
    int64_t until = g_now_us + 180000000LL;
    int d = -1;
    while (g_now_us < until && (d = sim_phone_find(to, r0, needle)) < 0) sim_run_for(0.05);
    if (d >= 0) ev("deliver", to->node, to->line_us[d], "%04X|%s", id, to->nick);
    int a = sim_wait_line(from, l0, "ACK ", 120);
    if (a >= 0) ev("ack", from->node, from->line_us[a], "%04X|%s", id, from->nick);
    CHECK(d >= 0, "%s -> %s: mesaj teslim edildi", from->nick, to->nick);
    CHECK(a >= 0, "%s -> %s: gondericiye onay dondu", from->nick, to->nick);
    return d >= 0;
}

static void sc_malatya(void)
{
    int N = getenv("N") ? atoi(getenv("N")) : 600;
    g_range_m = getenv("R") ? atof(getenv("R")) : 750;
    int tries = 0;
    while (g_node_count < N && tries < 2000000) {
        tries++;
        double x = -7200 + sim_rand01() * 14600, y = -4400 + sim_rand01() * 8700;
        if (!in_malatya(x, y)) continue;
        bool close = false;
        for (int i = 0; i < g_node_count && !close; i++) {
            double dx = g_nodes[i].x - x, dy = g_nodes[i].y - y;
            if (dx * dx + dy * dy < 160.0 * 160.0) close = true;
        }
        if (!close) sim_add_node(x, y, true);
    }
    printf("  %d kart, menzil %.0f m\n", g_node_count, g_range_m);
    if (g_trace) {
        fprintf(g_trace, "{\"k\":\"nodes\",\"range\":%.0f,\"poly\":[", g_range_m);
        for (int i = 0; i < MALATYA_NP; i++) fprintf(g_trace, "%s[%.0f,%.0f]", i ? "," : "", MALATYA_POLY[i][0], MALATYA_POLY[i][1]);
        fprintf(g_trace, "],\"xy\":[");
        for (int i = 0; i < g_node_count; i++) fprintf(g_trace, "%s[%.0f,%.0f]", i ? "," : "", g_nodes[i].x, g_nodes[i].y);
        fprintf(g_trace, "]}\n");
    }
    sim_start_nodes();
    sim_run_for(30);                                  // hepsi açılsın

    simphone_t *ahmet  = sim_phone("Ahmet",  "A1000001", "Ahmet");
    simphone_t *zeynep = sim_phone("Zeynep", "B2000002", "Zeynep");
    simphone_t *elif   = sim_phone("Elif",   "C3000003", "Elif");
    simphone_t *can    = sim_phone("Can",    "D4000004", "Can");
    simphone_t *mert   = sim_phone("Mert",   "E5000005", "Mert");
    simphone_t *selin  = sim_phone("Selin",  "F6000006", "Selin");
    simnode_t *k_ahmet  = &g_nodes[nearest_node(-5600, -2300)];
    simnode_t *k_zeynep = &g_nodes[nearest_node(5900, 2400)];
    simnode_t *k_elif   = &g_nodes[nearest_node(-1500, 2000)];
    simnode_t *k_can    = &g_nodes[nearest_node(300, -3200)];
    simnode_t *k_mert   = &g_nodes[nearest_node(3000, 300)];
    simnode_t *k_selin  = &g_nodes[nearest_node(-5000, 900)];
    simnode_t *k_merkez = &g_nodes[nearest_node(0, 0)];
    struct { simphone_t *p; simnode_t *k; } at[] = {
        {ahmet, k_ahmet}, {zeynep, k_zeynep}, {elif, k_elif}, {can, k_can}, {mert, k_mert},
    };
    for (int i = 0; i < 5; i++) {
        sim_phone_connect(at[i].p, at[i].k, true);
        ev("phone", at[i].k->idx, g_now_us, "%s", at[i].p->nick);
    }
    sim_run_for(5);

    phase("1. Sehrin bir ucundan obur ucuna", "Ahmet (bati) Zeynep'e (dogu, ~12 km) yaziyor. Paket yalnizca hedefe yaklasan kartlarla ilerler; uzaklasanlar susar.");
    malatya_send(ahmet, zeynep, k_zeynep, "Merhaba Zeynep, iyi misin?", false);
    sim_run_for(15);

    phase("2. Kuzeyden guneye", "Elif, sehrin guneyindeki Can'a yaziyor. Ayni yontem, farkli yon.");
    malatya_send(elif, can, k_can, "Toplanma alanindayiz", false);
    sim_run_for(15);

    phase("3. Alici bagli degil: kartinda bekler", "Selin'in telefonu kapali. Mesaj Selin'in kartinda saklanir, gondericiye SAKLANDI doner.");
    malatya_send(mert, selin, k_selin, "Neredesin Selin?", true);
    sim_run_for(10);
    phase("3b. Selin baglaniyor", "Selin kartina baglaninca bekleyen mesaj aninda teslim edilir; Mert'e onay gider.");
    int sl0 = selin->nlines, ml0 = mert->nlines;
    sim_phone_connect(selin, k_selin, true);
    ev("phone", k_selin->idx, g_now_us, "Selin");
    int d = sim_wait_line(selin, sl0, "|Neredesin Selin?", 10);
    if (d >= 0) ev("deliver", k_selin->idx, selin->line_us[d], "0000|Selin");
    int a = sim_wait_line(mert, ml0, "ACK ", 120);
    if (a >= 0) ev("ack", k_mert->idx, mert->line_us[a], "0000|Mert");
    CHECK(d >= 0, "saklanan mesaj Selin'e teslim edildi");
    CHECK(a >= 0, "Mert'e onay dondu");
    sim_run_for(15);

    phase("4. Zeynep tasiniyor", "Zeynep sehir merkezindeki baska bir karta gecer. Yeni kart, eski karta 'Zeynep artik bende' der.");
    sim_phone_disconnect(zeynep);
    sim_run_for(1);
    int zl0 = zeynep->nlines;
    sim_phone_connect(zeynep, k_merkez, true);
    ev("phone", k_merkez->idx, g_now_us, "Zeynep");
    char c[13], loc[40], line[128];
    card(k_zeynep, c);
    sim_loc_str(k_zeynep, loc, sizeof(loc));
    snprintf(line, sizeof(line), "PREV %s %s", c, loc);
    sim_phone_write(zeynep, line);
    int mv = sim_wait_line(zeynep, zl0, "MOVED ", 120);
    if (mv >= 0) ev("moved", k_zeynep->idx, zeynep->line_us[mv], "Zeynep");
    CHECK(mv >= 0, "eski kart tasinmayi kaydetti");
    sim_run_for(10);

    phase("4b. Eski adrese giden mesaj", "Ahmet hala eski karta yaziyor. Eski kart mesaji Zeynep'in yeni kartina yonlendirir; onay yeni karti Ahmet'e ogretir.");
    malatya_send(ahmet, zeynep, k_zeynep, "Yeni yerin neresi?", false);
    sim_run_for(10);
    phase("4c. Sonraki mesaj dogrudan", "Ahmet'in telefonu artik yeni karti biliyor: mesaj eski karta ugramadan gider.");
    malatya_send(ahmet, zeynep, k_merkez, "Tamam, geliyorum", false);
    sim_run_for(10);
    ev("end", -1, g_now_us, "bitti");
    stats("malatya");
}

static void sc_rand(void)
{
    int N = getenv("N") ? atoi(getenv("N")) : 60;
    double K = getenv("K") ? atof(getenv("K")) : 8;
    int M = getenv("M") ? atoi(getenv("M")) : 15;
    place_random(N, K);
    sim_start_nodes();
    sim_run_for(3);
    int ok = 0, dup = 0, tried = 0;
    long tx_sum = 0, ideal_sum = 0;
    double lat_sum = 0;
    for (int m = 0; m < M; m++) {
        int s, t, h;
        do { s = (int)(sim_rand01() * N); t = (int)(sim_rand01() * N); h = bfs_hops(s, t); } while (s == t || h < 3);
        char ua[9], ub[9];
        snprintf(ua, sizeof(ua), "A%07X", m); snprintf(ub, sizeof(ub), "B%07X", m);
        simphone_t *a = sim_phone("gonderen", ua, "gonderen");
        simphone_t *b = sim_phone("alici", ub, "alici");
        sim_phone_connect(a, &g_nodes[s], true);
        sim_phone_connect(b, &g_nodes[t], true);
        sim_run_for(0.5);
        long tx0 = sim_total_tx();
        int l = send_msg(a, &g_nodes[t], b, "rastgele");
        int r = -1;
        int64_t t0 = g_now_us, end = g_now_us + 300000000LL;
        while (g_now_us < end) {
            sim_run_for(0.25);
            if (sim_phone_find(a, l, "ACK ") >= 0) { r = 1; break; }
            if (sim_phone_find(a, l, "TIMEOUT") >= 0) { r = 0; break; }
        }
        double lat = (g_now_us - t0) / 1e6;
        sim_run_for(20);                               // geç kalan kopyalar da sayılsın
        long tx = sim_total_tx() - tx0;
        int got = sim_phone_count(b, 0, "|rastgele");
        tried++;
        if (got >= 1) ok++;
        if (got > 1) dup++;
        tx_sum += tx; ideal_sum += 2 * h; lat_sum += lat;
        printf("    %2d: %3d -> %3d  en kisa %d atlama  yayin=%3ld (ideal %2d)  %s %.1f sn\n", m, s, t, h, tx, 2 * h,
               r == 1 ? "ACK" : (r == 0 ? "TIMEOUT" : "?"), lat);
        sim_phone_disconnect(a);
        sim_phone_disconnect(b);
    }
    printf("  teslim %d/%d  kopya %d  ort. yayin %.1f (ideal %.1f, oran %.2f)  ort. sure %.1f sn\n", ok, tried, dup,
           (double)tx_sum / tried, (double)ideal_sum / tried, (double)tx_sum / ideal_sum, lat_sum / tried);
    CHECK(ok == tried, "hepsi teslim");
    stats("rastgele");
}

int main(int argc, char **argv)
{
    if (argc < 2) { fprintf(stderr, "kullanim: meshsim <senaryo> [tohum] [-v]\n"); return 2; }
    uint64_t seed = argc > 2 ? strtoull(argv[2], NULL, 10) : 1;
    for (int i = 1; i < argc; i++) if (!strcmp(argv[i], "-v")) g_verbose = 1;
    if (getenv("GAP")) g_load_gap = atof(getenv("GAP"));
    sim_init(getenv("DYLIB") ? getenv("DYLIB") : "build/node.dylib", seed);
    if (getenv("TRACE")) g_trace = fopen(getenv("TRACE"), "w");
    const char *s = argv[1];
    printf("== %s (tohum %llu)\n", s, (unsigned long long)seed);
    if (!strcmp(s, "line")) sc_line();
    else if (!strcmp(s, "store")) sc_store();
    else if (!strcmp(s, "move")) sc_move();
    else if (!strcmp(s, "move_stored")) sc_move_stored();
    else if (!strcmp(s, "timeout")) sc_timeout();
    else if (!strcmp(s, "malatya")) sc_malatya();
    else if (!strcmp(s, "dirdesk")) sc_dirdesk();
    else if (!strcmp(s, "reboot")) sc_reboot();
    else if (!strcmp(s, "detour")) sc_detour();
    else if (!strcmp(s, "directory")) sc_directory();
    else if (!strcmp(s, "admin")) sc_admin();
    else if (!strcmp(s, "load")) sc_load();
    else if (!strcmp(s, "reconnect")) sc_reconnect();
    else if (!strcmp(s, "lossy")) sc_lossy();
    else if (!strcmp(s, "noloc")) sc_noloc();
    else if (!strcmp(s, "grid1")) sc_grid1();
    else if (!strcmp(s, "rand")) sc_rand();
    else { fprintf(stderr, "bilinmeyen senaryo\n"); return 2; }
    sim_flush_logs();
    int le = log_errors();
    if (le) printf("  uyari: kart gunluklerinde %d ESP_LOGE satiri\n", le);
    if (g_errors) { printf("  FAIL simulatorun yakaladigi protokol hatasi: %d\n", g_errors); g_fail++; }
    printf("== %s: %s\n", s, g_fail ? "BASARISIZ" : "GECTI");
    fflush(stdout);
    if (g_trace) fclose(g_trace);
    _exit(g_fail ? 1 : 0);
}
