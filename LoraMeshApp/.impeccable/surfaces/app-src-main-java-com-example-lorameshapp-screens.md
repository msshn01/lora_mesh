---
version: 1
slug: "app-src-main-java-com-example-lorameshapp-screens"
primary_target: "app/src/main/java/com/example/lorameshapp/screens"
related_targets: []
---

# Surface: LoRa Mesh Android app (all screens)

Scope: onboarding, Sohbetler (list + new chat sheet + name search + intro requests), sohbet detayı, Ağ (BLE scan, connected card, Kart Kur/Yönet), Kayıt (BLE log), Kimlik kartım sheet.
Mode: Operate. Audience and job: see PRODUCT.md (off-grid messaging under stress; card admins; demo table).
Constraints: Material 3 components and navigation; Turkish copy; 48 dp targets; light and dark schemes; system font scale; Remove-animations honored.
Open decisions: none blocking. Design choice delegated by the user ("orası sana kalmış"); decision page skipped, assigned direction built unattended.

## Direction contract

THESIS: A message is a passenger on a metro line: the app draws every message's journey as a line diagram (phone → card → hops → recipient's card → recipient). Refuses the category default, a WhatsApp-green bubble clone, and its opposite, a dark radio-terminal costume.

OWN-WORLD: Cool platform-tile ground (light #F5F6F3 / dark #0F1216), a deep line-blue station band (#1F48C9 light / #1A2C6E dark) as the shell header, metro line roundels in eight line colours as contact avatars, station dots (white fill, coloured ring) and 3 dp line strokes, state colours only where they carry meaning (green delivered, amber stored, red failed). Roboto through the Material type scale, tabular figures for IDs, hops and times; flat tonal surfaces, no gradients or glow.

STORY: The user sees at a glance whether they are on the network (the station band names the card they are standing at), who they talk to (line roundels), and exactly where each message is on its line; they connect, add a person by QR or name, send, and retry a broken line with one tap.

FIRST VIEWPORT: Station band top app bar: card place name (or "Bağlı değil") + connection state + Kimlik (QR) action. Below: intro request cards, then the conversation list (roundel, name, last line with status icon, time, unread count). Extended FAB "Yeni sohbet" bottom-right. Navigation bar: Sohbetler · Ağ · Kayıt.

FORM: Transit line-diagram (Turkish metro/bus route map) world, candidate 4 of 7 grounded directions; seed:05dba5050d1cb498. Raises kept from declined challengers: flat unmodulated colour fields and one motion timing grammar (from zoo-gardens guide map); tabular numerals and strict contrast for every number (from datamatics); state as precisely drawn marks, one stroke weight everywhere (from centre-rail reference setting).

FINISH: "unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance"

Signature interaction: the route track under each sent message — SENDING fills the first segment, SENT runs a dot along the line, STORED stops amber at the last station (hollow), DELIVERED fills the line green and lands the end station, FAILED breaks the line red with a 48 dp "Tekrar dene".
Motion grammar: Material shared-axis X for chat push/pop, fade-through between top-level tabs, item placement animation in lists, 300–400 ms emphasized-decelerate; one authored moment = the route line drawing.
