# Debugexperiment: Audio-SETUP-Latenz

Basis: installierte Kombi `10cbe8b`, 02.12.2026. **Nicht installiert oder am
Gerät abgenommen.** Kein Nachweis einer Ursache der gefühlten 3–5 Sekunden.

## Ein Parameter, nur 102/media

`debug.cardeck.audio_setup_latency_ms`: leer = unverändert; zulässig sind
kanonische Dezimal-Integer **32..2000** (keine Vorzeichen, Leerzeichen oder
führenden Nullen). Release liest die Property nicht und reicht den Originalplan
byteidentisch weiter. Leere/ungültige Werte verändern ebenfalls keine Planbytes.

Die Property wird einmal vor dem ersten verschlüsselten Session-SETUP gelesen
und für diese Verbindung eingefroren. **Änderungen wirken erst ab nächster
Session**, nie live oder erst beim dynamischen Audiozuschalten. Leer/ungültig
oder Release erzeugen keinen Observer und keine zusätzliche Entschlüsselung/
RTSP-Verarbeitung im Socket-Schreibpfad. Spätes Aktivieren startet insbesondere
keinen Observer mit geratenem Nonce-Zähler.

Der zentrale Dispatcher `AirPlayLink.runFirmwareSetupPlan` verwendet diesen
Snapshot direkt vor `nativeAirplaySetupPlan`. Das erfasst den normalen nativen
`endpointPlanJsonFromInfo`, den dynamischen `endpointAudioPlanJsonFromInfo` und
den Kotlin-Fallback `setupPlanJson`. Nur genau ein Audioeintrag mit
`streamType=102`, `audioType=media` und vorhandener Integerlatenz wird verändert.
Mehrdeutige/duplizierte/malformed Pläne bleiben unverändert (`unapplied`), ohne
den normalen Audioaufbau zu unterbrechen.

Nur `audioLatencyMs` wird ersetzt. Tunnel, Screen, Typ, Codec, Format, Ports, spf,
Schlüssel, Capture, Pacer, RTP-Phase, Lead und Zeitstempel bleiben unverändert.
Auch `latencyMin/Max` bleiben erhalten: positives `audioLatencyMs` hat im
referenzierten Type102-Receiver Vorrang; die beiden anderen Felder sind Samples,
nicht Millisekunden. Ihr Auftreten muss beim späteren Wire-Vergleich mitgeprüft
werden; keine stillschweigende Einheitenumrechnung.

`AudioProfile.latencyMs` wird ausschließlich im Fallback-Planbuilder verwendet,
nicht im Sender-Zeitstempelpfad. Es bleibt unverändert; der Override greift
danach zentral. Es wird kein Type100/101-/AAC-ELD-Vergleich versteckt eingebaut.

## Wire-Gate vor jeder Hörmessung

`AUDIOSETUPEXP PLAN ... original=250 requested=150 wire=unverified`
belegt nur den vorgeschlagenen Plan, **nicht** das Verhalten der vorkompilierten
Rust-Bibliothek.

Der passive Observer liest die tatsächlichen Rust-Ausgangsbytes unmittelbar am
Socket-Schreibpfad. Bei verschlüsseltem RTSP entschlüsselt er eine **Kopie** mit
dem bestehenden Control-Write-Key, ohne Transportbytes, Zähler oder Rust zu
verändern. Er folgt ab Session-SETUP allen ausgehenden Frames einschließlich
RECORD/command bis zu späteren dynamischen Audio-SETUPs. Kein vorgebliches
Wire-JSON wird aus dem Plan erzeugt.

Nur eindeutig erkannte Binary-Plist-SETUPs mit genau einem 102/media-Stream
erzeugen `AUDIOSETUPEXP WIRE CSeq=... bodyKind=bplist00 ... audioLatencyMs=...`.
Es werden ausschließlich erlaubte Skalarfelder ausgegeben, keine kompletten
Session-SETUP-Bodies, Host-/Pairing-Identitäten, Connection-IDs oder Schlüssel.
Malformed/unbekannte Bodies ergeben **keine Bestätigung**.

Eine Bestätigung verlangt außerdem eine aktive, dieser Verbindung gehörende
Planrunde und die beobachtete SETUP-Reihenfolge des Plans (Tunnel/Screen/Audio,
FIFO). CSeq muss strikt steigen; Connection-ID wird intern nur für Ownership/
Replay-Abwehr gehalten, nie geloggt. Ein neuer dynamischer Plan bekommt eine
eigene Runde. Bereits konsumierte/verspätete SETUPs, übersprungene oder
unvollständig abgeschlossene Runden, doppelte IDs, falsche Reihenfolge oder
fremder Finish-Owner sperren weitere Bestätigungen dieser Verbindung konservativ
bis zur nächsten Session. Höchstens32 Planrunden/Audio-IDs werden verfolgt.

`audioFormat`, `controlPort`, `spf`, Inputrichtung und explizite weitere
Profilfelder müssen zum tatsächlich ausgewählten Plan passen. Fehlende
Erwartungen (z. B. kein Port im Kotlin-Fallback) ergeben nur `unverified`.
Für den bekannten AAC-LC-Bit22-Pfad sind die nativen Generierungsdefaults
spf1024/HighAccuracy=true hinterlegt, nicht für unbekannte Codecs. Ein
Wirewert150 allein kann nicht bestätigen. Die ausgehende CSeq ist vorher nicht
aus JNI abrufbar: Bindung erfolgt durch die vollständige beobachtete,
monotone FIFO-Folge zwischen Planstart und -ende, nicht durch eine erfundene
vorgegebene CSeq. Ohne aktive Runde bleibt auch ein korrektes Profil unbestätigt.

- `status=confirmed`: beobachteter Wert entspricht dem vom Original abweichenden
  Override. Bestätigt **ausgehenden Request**, nicht HU-Annahme oder Playout.
- `status=unchanged`: Wirewert ist weiterhin der Originalwert (auch bei expliziter
  Baseline250). Insbesondere `requested=150 audioLatencyMs=250` ist **kein**
  wirksamer A/B-Lauf.
- `status=mismatch`: Wirewert ist weder Original noch angeforderter Wert.
- `status=unverified` oder fehlende WIRE-Zeile/gestoppter Observer: keine
  belastbare Bestätigung. Nicht aus PLAN-Zeilen auf Wirksamkeit schließen.

JVM-Tests verwenden den echten 244-Byte-CSeq7-Body aus dem übergeordneten Projekt
`native_debug.log:31483` (19:41:58Z) und einen nur im Latenzbyte geänderten Body.
Sie belegen Parser/Diagnose, **nicht** einen nativen 150-ms-Request. Historisch
ist nur der250-ms-Body am Gerät belegt, kein150-ms-Body. Native
Host-/Replay- und Gerätebeleg fehlen.

## Späterer freizugebender Standtest (hier nicht ausgeführt)

Keine Installation oder Propertyänderung ohne Geräteübergabe und Freigabe.
Im stehenden Auto mit Musik/Spotify, **ohne Video-/Lip-Sync-Test**:

1. Frische Verbindung mit expliziter Baseline250; WIRE250 und sonst gleiche
   Typ-/Format-/spf-/Portbedingungen sowie erfolgreichen Audioaufbau prüfen.
2. Nächste frische Verbindung mit150 (oberhalb der vom BMW angekündigten131ms).
   Erst WIRE150 `confirmed` abwarten. Bei250/fehlendem Gate abbrechen, nicht
   ersatzweise Codec, Typ, Lead oder Timing verändern.
3. Bedingungen abwechseln (z. B.250–150–150–250). Gleicher lokaler Spotify-Player,
   keine Connect-Remote-Session, keine Crossfade-/Normalisierungsänderung.
   Pro Bedingung **3–5** kontrollierte Titelwechsel messen: tatsächlicher
   Tastendruck/Loslassen bis **hörbar neuer Inhalt** mit Stoppuhr; Werte einzeln,
   Median und Spannweite notieren. Auch Aussetzer/Verbindungsabbrüche erfassen.
4. Stoppuhr und unterschiedliche Titelübergänge haben Messunsicherheit;
   Millisekundenpräzision oder Kausalität daraus nicht behaupten. HID→Metadaten,
   RTP−HU-Proxy und angekündigte131ms sind keine Playoutmessung.
5. Bei Stottern, zusätzlichem Abbruch oder Regression auf250/leer zurück,
   frisch verbinden und Gate prüfen. Keine persistente Boot-Property anlegen.

Offline gibt es weder eine gemessene Hörverbesserung noch eine Empfehlung,
globale Defaults zu ändern.
