# Isolierte REMOTE_SUBMIX-Probe

Nur Diagnose, kein Produktfix. Kein APK, keine Installation oder Verbindung zur
CarDeck-App, keine Display-/VDM-/Shizuku-Änderung. Der Prozess setzt weder
Lautstärke noch Einstellungen. Er aktiviert **vorübergehend das systemweite
Submix-Medienrouting**; nach `release()` bzw. Prozessende wird es freigegeben.
Keine Mikrofonquelle, kein PCM-Export: nur Samplezahl, Nichtnullzahl, Peak und RMS.

## Lokal bauen und testen

```sh
python3 tools/submix-probe/build.py
```

JDK 17 und vorhandenes SDK 34/D8 35, keine neuen Abhängigkeiten. Hosttests
prüfen die drei Identitäten, echte Caller-UID, Source 8, beide erlaubten Raten,
begrenzte Dauer sowie PCM-Pegelberechnung.

Ausgabe: `build/submix-probe/submix-probe.jar` (DEX-JAR).

## Gerät: ausschließlich nach separater Freigabe durch den Lead

Nicht vom Ersteller dieser Probe ausgeführt. Nur im Stand testen. Zuerst mit dem
Lead andere Audioaufnahmen/scrcpy koordinieren: konkurrierende Recorder und
bereits aktive MediaProjection-Mixes können das Ergebnis verfälschen.
Spotify muss tatsächlich spielen und die Medienlautstärke muss nachweislich
größer 0 sein. Lautstärke vor/nach jedem Lauf separat protokollieren; die Probe
selbst verändert sie nicht.

Einmalig nach Freigabe die JAR nach `/data/local/tmp/cardeck-submix-probe.jar`
übertragen. Es wird keine App installiert.

Jede Tabellenzeile als **eigenen** Prozess ausführen:

| tatsächlicher Prozess | Modus | Attribution |
|---|---|---|
| Root (`su -c`) | `root-root` | UID 0, Paket `root`, eigene PID |
| Root (`su -c`) | `root-shell` | UID 2000, Paket `com.android.shell`, eigene PID |
| normale ADB-Shell, **ohne su** | `shell-shell` | UID 2000, Paket `com.android.shell`, eigene PID |

Für jeden Modus zuerst `48000 2`, danach `44100 2` (insgesamt sechs Läufe).
Grundkommando innerhalb der jeweiligen Root- bzw. Shell-Umgebung:

```sh
CLASSPATH=/data/local/tmp/cardeck-submix-probe.jar app_process /system/bin io.github.shaonialife.cardeck.diagnostics.SubmixProbe root-root 48000 2
```

Beispielbefehle für den Lead, **nicht automatisch ausführen**:

```sh
adb -s 324a2cc8 push build/submix-probe/submix-probe.jar /data/local/tmp/cardeck-submix-probe.jar
adb -s 324a2cc8 shell "su -c 'CLASSPATH=/data/local/tmp/cardeck-submix-probe.jar app_process /system/bin io.github.shaonialife.cardeck.diagnostics.SubmixProbe root-root 48000 2'"
adb -s 324a2cc8 shell "su -c 'CLASSPATH=/data/local/tmp/cardeck-submix-probe.jar app_process /system/bin io.github.shaonialife.cardeck.diagnostics.SubmixProbe root-shell 48000 2'"
adb -s 324a2cc8 shell 'CLASSPATH=/data/local/tmp/cardeck-submix-probe.jar app_process /system/bin io.github.shaonialife.cardeck.diagnostics.SubmixProbe shell-shell 48000 2'
```

Die letzten drei Befehle mit `44100` wiederholen. Ausgabe einschließlich stderr
und die zeitgleichen AudioFlinger-/AudioPolicy-/SELinux-Meldungen sichern.
Keine laufenden Root-Display-Prozesse beenden oder umstellen.

## Auswertung / Grenzen

- Falsche tatsächliche UID oder unzulässige Parameter: Abbruch vor AudioRecord.
- `INITIALIZED` und `RESULT samples>0`: Initialisierung und Lesen funktionieren.
- `nonzero>0`: tatsächlich Audio empfangen; `nonzero=0` allein ist kein
  Initialisierungsfehler (Stille, Volume 0 oder Routing möglich).
- Normales Ende: `RELEASED`; Fehler: vollständiger Java-/Reflection-Stacktrace.
- Lesen erfolgt nonblocking und zeitbegrenzt. Ein unabhängiger 12-s-Watchdog
  beendet ausschließlich den Probeprozess bei hängenden Framework-Aufrufen.
  Normaler Cleanup: Stop plus Release im finally; bei hartem Watchdog beendet
  Prozess-/Binder-Tod die native Verbindung.
- Root→Shell ist **delegierte Attribution**, kein UID-Wechsel. Erfolgt dort eine
  Ablehnung, ist erst die serverseitige Fehlermeldung der konkrete Ursachenbeleg.
- Standalone-Root kann eine andere SELinux-Domain als Shizuku haben. Die Probe
  protokolliert `/proc/self/attr/current`; Erfolg hier beweist nicht automatisch
  Erfolg im bestehenden `car_input`.
- Keine Schlussfolgerung zur BMW-Audiolatenz oder zum RTP-Timing.

Die ursprüngliche Probe ließ die App-Klassen unverändert. Nach erfolgreichen
Ergebnissen aller sechs Varianten nutzt der Produktfix einen eigenen
AudioContext im Root-Service. Dessen Erfolg im tatsächlichen `car_input`
bleibt separat am Gerät zu prüfen; die Einzelursache wurde nicht isoliert.
