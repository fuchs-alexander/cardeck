# HU-Mikrofon Stufe 1: Debug-WAV

## Auftrag und Freigabe

Nur Implementierung, TDD, Checks, unabhängiges Review, Commit/Push in den Fork
und Übergabe an Theme; keine Produktinstallation, keine Props am Gerät setzen,
kein Autotest. Ausschließlich ein separat koordinierter synthetischer nativer
Standalone-Harness darf jetzt auf dem 8T laufen. Keine Firewall-/VPN-/Bootänderung.
Mac-Umsetzung, da Dell noch keine Toolchain hat. Keine Rust-Quellen vorhanden,
Upstream nicht fragen.

Ziel der späteren HU-Abnahme im Stand: verständliche Sprache vom BMW-Mikrofon
in einer privaten WAV-Datei unter App-files. Ein SETUP200, UDP-Pegel oder
synthetische Fixture sind kein BMW-Sprachbeweis.

## Abbauentscheidung des Nutzers

Selektiven Abbau höchstens ca.0,5 Arbeitstag untersuchen: unterstützter nativer
Request-/Planpfad oder bestehender Kotlin-Sealed-Control-Pfad. Keine Offset-Calls,
Handle-Casts, Binärpatches oder unabhängige CSeq-/Nonce-Injektion. Ohne belegten
selektiven Weg ist für dieses Experiment ausdrücklich zulässig:
**WAV finalisieren → globaler TEARDOWN → regulärer Retention-Reconnect.**
Dieser Fallback unterbricht vorübergehend auch Bild und Musik und wird
ausdrücklich geloggt. Er ist keine Speech-only-Abnahme.

## Aktivierung und Ownership

- `debug.cardeck.voice_mic_probe` exakt `1` und Debug-Build; sonst kein Socket,
  Key, Decoder, WAV, Streamrequest oder Reconnect. Release immer aus.
- Prop bei Verbindungsbeginn als Experimententscheidung erfassen; keine
  stille Aktivierung im Release oder durch UI/Prewarm.
- Sessiongeneration + Speechgeneration besitzen genau einen Probe-Owner.
- Nur eindeutig etablierter eigener Assistant-Voice-Lifecycle startet die
  Aufnahme. Prewarm1, ButtonUp3, requestUI oder speechActive allein genügen nicht.
- Voice-Beobachtung muss auch ohne laufende Musik funktionieren. Bestehende
  tokengebundene Musikpause/-fortsetzung nicht ersetzen oder lockern.
- Kein Injector, AudioRecord, Mikrofonrouting, Claude-Permission-/AppOps-Setter,
  Volume-/Mute-/Gain-Setter. Claude bleibt am bisherigen Handy-Mikrofon.

## Request und Streamisolierung

Vor SETUP eigenen UDP-Empfangsport am BMW-Netz binden. Eigenständige positive
Connection-ID mit kollisionsgeprüfter Sessionownership.
Request Main100, `audioType=speechRecognition`, `audioFormat=0x08000000`,
24kHz/Mono AAC-ELD. `dataPort` ist unser lokaler Empfangsport; nicht den
HU-Responseport als Inputport verwenden.

Bestehenden Media102-Plan/Sender nicht umwidmen, dessen Outputkey nicht verwenden.
Eingehende SETUP-Ereignisse der Probe ausschließlich zur eigenen Transaktion
zuordnen. Kein bestehender Audio-Sender darf mit Main100-Responsefeldern neu
konfiguriert werden. SETUP und nötiges RECORD über native Session und
atomaren controlDrainer mit bestehender Pending-/CSeq-/Nonceverwaltung.
Kein zweiter Kontrollsocket und kein konkurrierender RTSP-Leser.

## Empfang, Authentifizierung und Decode

Nur aktiver HU-/Netz-/Sessionursprung. Beschränkte Datagrammgröße, Queue und
Reorder-/Replayverwaltung. Eigener HKDF-SHA512-Inputkey aus derselben
Pairing-sharedSecret und eigenen Connection-ID:
`DataStream-Salt<decimalConnectionId>`, `DataStream-Input-Encryption-Key`.
Keine Keys, sharedSecrets, Rohpakete oder Sprachinhalte im Log.

Belegtes Envelope: RTP12, AAD Bytes4..11, ChaCha20-Poly1305-Tag16,
Nonce8LE am Paketende, AEAD-Nonce vier Nullbytes plus diese8Bytes.
Ungültige Tags, Replay, falscher Ursprung und übergroße/malformed Pakete
niemals dekodieren. Nicht authentifizierte Seq/PT nicht als sicheren
Streamidentitätsbeweis verwenden. Lücken begrenzt behandeln, alte Sprache nicht
wiederholen. Vollständige AUs vor MediaCodec; Framing/SPF im Request festlegen,
Response validieren, nicht anhand beliebiger Decoderfehler durch Formate raten.
512-Sample-ELD ist synthetisch belegt, BMW-Framing bleibt Geräteabnahme.
Nicht unterstütztes Framing klar melden und geordnet beenden.

MediaCodec `audio/mp4a-latm`, ELD-AOT39/24kHz/Mono, passende ASC.
Nur bestätigtes PCM16/24kHz/Mono in WAV übernehmen; keine Wiedergabe.

## WAV, Grenzen und Diagnose

Private separate Dateien unter `files/voice-mic-probe/`, eindeutige Namen,
CREATE_NEW-Semantik; keine vorhandenen Dateien überschreiben oder löschen.
PCM16LE, RIFF-Header beim Ende korrekt finalisieren. Höchstens60s pro Probe,
höchstens3MiB PCM pro Datei und30MiB vorhandener Probe-Dateibestand;
bei vollem Budget keine neue Aufnahme, vorhandene Belege erhalten.
Kein automatischer Export/Upload/Sharing und keine Aufnahme in Git.

Logs nur Status, Session-/Speechkorrelation, Ports/Format ohne Secrets,
Paketzähler/Authfehler/Dropzähler, PCM-Frames/Peak/RMS und relativer WAV-Pfad.
Pegel maximal einmal je Sekunde; keine unbeschränkten Paketlogs.
Klare Unterscheidung request-sent, setup-accepted, authenticated-packets,
decoded-PCM und WAV-finalized; keines davon automatisch „BMW-Sprache bewiesen“.

## Ende und Fehler

Stop idempotent bei bestätigtem Voice-Ende, Timeout/Dateilimit, Decoder-/I/O-
Fehler, Sessionretire oder Disconnect. Socket zuerst schließen/unblocken,
Worker geordnet beenden, Decoder erst nach Workerabschluss freigeben,
WAV finalisieren, eigene Keys verwerfen. Keine alten Callbacks in neue Session.

Bei möglicherweise gesendetem Main100-SETUP muss dessen Remotezustand ebenfalls
beendet werden. Ohne belegten selektiven Abbau genau einmal globaler
TEARDOWN/Close über vorhandenen Retentionpfad; keinen Nutzer-AUTO_STOP,
App-force-stop oder Media-PLAY-Fallback verwenden.
Reconnect darf Experiment nicht selbständig wieder starten: erst ein neuer
eindeutig erkannter Voice-Lifecycle kann eine neue Probe auslösen.
Abbruch/Retire einer alten Generation darf neue Sitzung nicht schließen.
Falls der Reconnect am realen BMW nicht automatisch gelingt, ehrlich melden;
keine Garantie aus JVM-Tests ableiten.

## Verifikation und Auslieferung

TDD: Gate, Generation/Retire, Lifecycle ohne Musik, einmaliger Fallback,
staleCallback, Requestfelder/Responseownership, KDF-Vektoren,
auth/replay/order/loss/malformed, WAV-Header/Limits/I/O-Fehler, Worker-Cleanup.
Tests mit echten Algorithmen/Dateien und synthetischer Crypto, keine behauptete
MediaCodec-/HU-Abnahme in JVM. Vorhandene Produkt-Suite erhalten.
Spotless, Unit-Tests, Lint, Standard-Debug-Assemble, Remote-Kotlin-Kompilierung;
volle native Replays versuchen und fehlende Hostbibliotheken offen ausweisen.
Frische unabhängige Reviews und Schlussverifikation vor Commit/Push.

Nutzerablauf im Stand, erst nach späterer Install-/Gerätefreigabe:
stabile Sitzung → Prop setzen und neue Verbindung → Voice freihändig starten →
Testsatz nur Richtung BMW-Mikro sprechen → Voice beenden → erwarteten
Reconnect beobachten → WAV auslesen/anhören → Probe aus, neue Verbindung.
Claude versteht dabei weiterhin das Handy-Mikrofon; kein Injector-/Echo-Test.

Injector-Negativkontrollen bleiben eigener, nicht blockierender Abnahmestrang.
