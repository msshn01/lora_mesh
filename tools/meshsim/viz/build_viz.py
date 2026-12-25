#!/usr/bin/env python3
"""meshsim'in TRACE çıktısını (jsonl) tek dosyalık, internetsiz açılan görsel sayfaya gömer.

Kullanım:  python3 viz/build_viz.py viz/malatya.jsonl viz/malatya_simulasyon.html
"""
import json
import re
import sys

# Simülatör ASCII yazar; sunumda Türkçe karakterli metin gösterilsin
PHASES = {
    '1.': ('1. Şehrin bir ucundan öbür ucuna',
           'Ahmet (batı) Zeynep\'e (doğu, ~12 km) yazıyor. Paket yalnızca hedefe yaklaşan kartlarla ilerler; uzaklaşan ve dilim dışında kalan kartlar susar.'),
    '2.': ('2. Kuzeyden güneye',
           'Elif, şehrin güneyindeki Can\'a yazıyor. Aynı yöntem, farklı yön: yine ince bir hat, şehrin geri kalanı sessiz.'),
    '3.': ('3. Alıcı bağlı değil: mesaj kartında bekler',
           'Selin\'in telefonu kapalı. Mesaj Selin\'in kartında saklanır, Mert\'e "kartında bekliyor" (SAKLANDI) cevabı döner.'),
    '3b.': ('3b. Selin bağlanıyor',
            'Selin kartına bağlanınca bekleyen mesaj anında teslim edilir; Mert\'e teslim onayı gider.'),
    '4.': ('4. Zeynep taşınıyor',
           'Zeynep şehir merkezindeki başka bir karta geçer. Yeni kart, eski karta "Zeynep artık bende" der.'),
    '4b.': ('4b. Eski adrese giden mesaj',
            'Ahmet hâlâ eski karta yazıyor. Eski kart mesajı Zeynep\'in yeni kartına yönlendirir; dönen onay yeni kartı Ahmet\'in telefonuna öğretir.'),
    '4c.': ('4c. Sonraki mesaj doğrudan',
            'Ahmet\'in telefonu artık yeni kartı biliyor: mesaj eski karta uğramadan doğrudan gider.'),
}

TX_RE = re.compile(r'TX (\S+) #([0-9A-F]{4}) \S+ hop=(\d+) leg=([0-9A-F]{2}) (\S+)( TEKRAR)?')


def main(src, dst):
    nodes = None
    ev = []
    with open(src, encoding='utf-8', errors='replace') as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            o = json.loads(line)
            k = o['k']
            if k == 'nodes':
                nodes = o
                continue
            t = round(o['t'], 4)
            n = o.get('n', -1)
            m = o.get('m', '')
            if k == 'tx':
                r = TX_RE.match(m)
                if not r:
                    continue
                ev.append([t, 'tx', n, r.group(1), r.group(5), r.group(2), 1 if r.group(6) else 0, int(r.group(3))])
            elif k in ('sil', 'can'):
                ev.append([t, k, n])
            elif k == 'phase':
                title, _, desc = m.partition('|')
                key = title.split(' ')[0]
                if key in PHASES:
                    title, desc = PHASES[key]
                ev.append([t, 'phase', -1, title, desc])
            elif k in ('send', 'deliver', 'ack', 'stored'):
                parts = m.split('|')
                ev.append([t, k, n, parts[0], parts[1] if len(parts) > 1 else ''])
            elif k in ('phone', 'moved'):
                ev.append([t, k, n, m])
            elif k == 'note':
                ev.append([t, 'note', n, m])
            elif k == 'end':
                ev.append([t, 'end', -1])
    if nodes is None:
        sys.exit('nodes satiri yok')
    # Açılış öncesi gürültüyü at: ilk adımdan 2 sn öncesinden başla
    first_phase = next((e[0] for e in ev if e[1] == 'phase'), 0)
    ev = [e for e in ev if e[0] >= first_phase - 2 or e[1] == 'phone']
    order = {'phone': 0, 'phase': 1}
    ev.sort(key=lambda e: (e[0], order.get(e[1], 2)))
    # Her adımın mesaj numaraları: istatistikler yalnızca o mesajın yayınlarını saysın
    # (önceki adımdan sarkan yayınlar karışmasın). Gönderimi olmayan adım öncekini devralır
    # ("Selin bağlanıyor"), taşınma adımı ise kendi penceresindeki her yayını sayar.
    cur_ids = []
    phase_ev = None
    for e in ev:
        if e[1] == 'phase':
            phase_ev = e
            inherit = e[3].startswith('3b')
            e.append(list(cur_ids) if inherit else [])
            if not inherit:
                cur_ids = []
        elif e[1] == 'send' and phase_ev is not None:
            phase_ev[5].append(e[3])
            cur_ids = phase_ev[5]
    # Karşılaştırma: aynı ilk mesaj kör taşkınla gitseydi (her kart bir kez yayar). Bu kısım
    # firmware değil, hesaplanan bir karşılaştırma; sayfada da öyle yazıyor.
    import math, random
    rnd = random.Random(1)
    xy = nodes['xy']
    R = nodes['range']
    first_send = next((e for e in ev if e[1] == 'send'), None)
    end_t = max(e[0] for e in ev) + 1.0
    if first_send is not None:
        src = first_send[2]
        hop = {src: 0}
        frontier = [src]
        while frontier:
            nxt = []
            for a in frontier:
                ax, ay = xy[a]
                for b in range(len(xy)):
                    if b in hop:
                        continue
                    bx, by = xy[b]
                    if (ax - bx) ** 2 + (ay - by) ** 2 <= R * R:
                        hop[b] = hop[a] + 1
                        nxt.append(b)
            frontier = nxt
        t0 = end_t + 1.5
        first_id = first_send[3]
        ours = sum(1 for e in ev if e[1] == 'tx' and e[5] == first_id)
        ev.append([end_t, 'phase', -1, '5. Karşılaştırma: kör taşkın olsaydı',
                   f'Aynı ilk mesaj, her kartın duyduğunu bir kez yaydığı klasik taşkınla gitseydi bütün şehir yayın yapardı: {len(hop)} yayın. Bizim yöntemle (onaylar dahil) {ours} yayın. (Hesaplanan karşılaştırma, firmware değil.)', ['KOR']])
        ev.append([t0 - 0.5, 'phone', src, 'Ahmet'])
        for b, h in sorted(hop.items(), key=lambda kv: kv[1]):
            ev.append([round(t0 + h * 0.9 + rnd.random() * 0.7, 3), 'tx', b, 'KOR', 'tasma', 'KOR', 0, h])
        ev.append([t0 + max(hop.values()) * 0.9 + 3, 'end', -1])
        ev.sort(key=lambda e: (e[0], order.get(e[1], 2)))
    data = {'range': nodes['range'], 'poly': nodes['poly'], 'xy': nodes['xy'], 'ev': ev}
    js = json.dumps(data, ensure_ascii=False, separators=(',', ':')).replace('</', '<\\/')
    tpl = open(__file__.replace('build_viz.py', 'template.html'), encoding='utf-8').read()
    open(dst, 'w', encoding='utf-8').write(tpl.replace('/*DATA*/', js))
    txs = sum(1 for e in ev if e[1] == 'tx')
    print(f'{len(nodes["xy"])} kart, {len(ev)} olay ({txs} yayin) -> {dst}')


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
