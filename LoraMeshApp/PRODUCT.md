# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users
People in a city whose cellular and internet service is down or unreliable (the motivating case is an earthquake in Malatya), who need to send short text messages to family, neighbours or responders. Each person carries an Android phone and connects over Bluetooth to a nearby fixed LoRa card (ESP32 + SX1278). Secondary users: the person who installs and administers a card (enters its place name, location and admin password), and the student team demonstrating the system on a table with three cards. (Confirmed by the user across the project conversation; the disaster framing is the user's own.)

## Product Purpose
An off-grid messenger. The phone talks to the card over BLE; cards relay messages to each other over 433 MHz LoRa using geographic routing (only cards closer to the destination relay), with store-and-forward when the recipient is away and handover when a person moves to another card. Success: a message reaches the right person with as few radio transmissions as possible, and the sender can see what happened to it (sending, on the air, stored at the recipient's card, delivered, failed).

## Positioning
No SIM, no internet, no central server. Directional (geographic) relaying instead of flooding, a network-side name directory with consent-based introductions, and per-message delivery state that reflects what the radio network actually did (hops, relay card, stored vs delivered).

## Operating Context
Used outdoors and indoors under stress, often one-handed, sometimes at night with low battery; also on a demo table during the graduation-project presentation. Identity is exchanged by QR scan, copied text, or name search in the directory. Cards are fixed and named by place ("Sanayi Camii onu").

## Capabilities and Constraints
- Message text max 47 ASCII characters; Turkish letters are simplified (ş→s). Nickname max 12 characters [A-Za-z0-9 ].
- 8-hex person ID, 12-hex card ID; "ESP-XXXX" short card names.
- Message states: SENDING, SENT (on the air), STORED (waiting at recipient's card), DELIVERED, FAILED (retry).
- Card admin: 6-digit setup code from the card's OLED, admin password, place label (24 chars), location, virtual range (table testing).
- Directory: opt-in "Adımla bulunabilirim", search returns ~1 km coarse areas, introductions must be accepted.
- Raw BLE log view for debugging and demos.
- UI language: Turkish.
- Disaster features (SOS / "Güvendeyim", assembly points) are proposed, not yet built.

## Brand Commitments
App name "LoRa Mesh". No logo or brand palette committed (existing orange accent is incidental, not a commitment — inferred).

## Evidence on Hand
Real protocol behaviour from the firmware simulator (tools/meshsim): delivery ratios, hop counts. No user testimonials or field-deployment data; do not invent any.

## Product Principles
- Truthful state: never show a message as delivered unless the network confirmed it.
- Works under stress: large targets, plain Turkish, no dead ends when offline.
- Consent before exposure: location and card are revealed only to people the user accepted.
- Radio is scarce: the UI never encourages chatter that wastes airtime.

## Accessibility & Inclusion
Must be legible in sunlight and darkness, at large system font sizes; 48 dp touch targets (inferred from the stress use case).
