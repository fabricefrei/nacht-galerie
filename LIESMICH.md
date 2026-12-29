# Nacht Galerie

Android-Galerie (ab Android 11) mit Bildeditor, RAW-Entwicklung und Immich.

## Verlauf
Wir arbeiten zu zweit an der App. Hier steht, wer wann was gemacht hat, das Neueste zuoberst.

- Vor dem Arbeiten: neuesten Stand holen und die Einträge lesen, die seit dem eigenen letzten dazugekommen sind.
- Bei jeder Änderung: eine Zeile mit Datum, Name und Inhalt ergänzen, im selben Commit oder Pull Request.

| Datum | Wer | Was |
|---|---|---|
| 29.12.2026 | Dirk | Bei grosser Schrift ragt die Zahl am Kommentarknopf, am Filterknopf der Suche und an den Bildern auf der Karte nicht mehr aus dem blauen Punkt |
| 29.12.2026 | Dirk | Bei grosser Schrift und schmalem Bildschirm steht das Datum über dem Foto gekürzt da («Do, 24. Dez.»), statt unter den HDR-Knopf zu rutschen. Der Hinweis im Kommentarfeld heisst «Kommentar» und hat so immer Platz |
| 28.12.2026 | Dirk | Version 1.14 (Code 20): Zwei Mängel bei grösster Schrift behoben. «HDR» unter der Sonne wächst nicht mehr mit, und «Bearbeiten» und «Löschen» stossen auf schmalen Handys nicht mehr aneinander |
| 27.12.2026 | Dirk | HDR direkt beim Foto bedienen, wie in der Fassung 1.11 der anderen Person: Jedes HDR-Foto hat in der Grossansicht neben den Details eine Sonne mit «HDR», ein Tipp schaltet HDR ein oder aus. Die feste Bildschirmhelligkeit mit Regler und Wert in Nits steht in den Details des Fotos, langes Drücken auf die Sonne öffnet sie direkt. Die langen Erklärtexte dazu entfallen, auch in den Einstellungen. Die Schalter unter «Allgemein» bleiben und zeigen denselben Stand. Der HDR-Knopf erscheint auch, wenn HDR ausgeschaltet ist, dafür sucht die App das HDR in jedem geöffneten Foto |
| 27.12.2026 | Dirk | Befunde aus dem Test der 1.13 behoben: HDR-JPG von Immich behalten beim Bearbeiten ihr HDR. «Zurück» fragt auch dann nach, wenn der Finger noch am Regler zieht. Lässt sich ein RAW nicht entwickeln, sagt die App, dass sie das eingebettete Vorschaubild bearbeitet, und wie gross es ist. Beim Ziehen an den Reglern rechnet die Grafikkarte allein, Farbsäume misst die App im Hintergrund. Beim Sichern liest sie keine grossen Flächen mehr von der Grafikkarte zurück, das bremste im Emulator danach die Regler. «Automatisch» bei den Farbsäumen lässt einen eigenen Wert bei Violett stehen |
| 26.12.2026 | Dirk | Version 1.13 (Code 19): Bildeditor überdacht, für alle Fotos gleich: Der Reiter RAW entfällt, Licht und Farbe entwickeln RAW-Fotos direkt mit dem Rechenkern, ohne Kern wie bisher in der App. HDR bleibt beim Bearbeiten erhalten, neu mit Regler «Leuchten» und Anzeige im Editor. Verdecktes, Retuschiertes und Weggeschnittenes ist auch im HDR-Zusatzbild weg, Retuschiertes ohne dunklen Fleck im hellen Himmel. Graupunkt und Farbsäume gibt es für jedes Foto, eigene Filter haben eine Stärke, nochmals auf «Auto» tippen holt die eigenen Werte zurück. «Werte kopieren» und «Gleich bearbeiten» gelten auch für RAW. Ein RAW lässt sich ohne Änderung sichern, Zurückgesetztes auch. Reicht der Speicher nicht für die volle Grösse, sagt es die App und fragt. Frühere Bearbeitungen sehen aus wie vorher. Im geteilten Bildschirm und in kleinen Fenstern stehen die Knöpfe links und rechts neben dem Bild, damit es gross genug bleibt |
| 26.12.2026 | Dirk | Rechenkern aus Nacht Studio eingebaut (Ordner `kern/`, Rust): RAW mit HDR entwickeln, Gainmap von HDR-Fotos lesen und bearbeitete Bilder als HDR-Foto sichern. Android zeigt das bearbeitete Bild schon im Editor in HDR. Handys mit 32 Bit rechnen weiter wie bisher. Zum Bauen einer Release-Version braucht es neu Rust und das NDK. Die APK wächst dadurch auf rund 8 MB, der Kern ist nur für 64-Bit-Handys (arm64) dabei |
| 26.12.2026 | Dirk | Freigaben laufen ohne Bestätigung durch. Der Signaturschlüssel bleibt in der Umgebung «freigabe», nur für `main` und Tags `v*` |
| 26.12.2026 | Dirk | Signaturschlüssel besser geschützt: Der Ablauf «Freigabe» bekommt ihn nur noch auf `main` und nach Dirks Ja (Umgebung «freigabe»). Setzt ein öffentliches Repository voraus |
| 26.12.2026 | Dirk | `dashboard.json` mit Titelbild und Screenshots für das Projekte-Dashboard, dazu die Regeln zum Nachführen in `AGENTS.md`. An der App ändert sich nichts |
| 26.12.2026 | Dirk | Alles zur Version 1.12 in einem Pull Request zusammengeführt. In der Suche wählt «Alle» nur die Treffer, die Vorschläge von Immich bleiben getrennt darunter. Das Feld für Stichworte bleibt über der Tastatur, die Vorschauen im Bilderstreifen kommen nach einem Netzausfall gleich nach, und eine geänderte Anzeigegrösse schneidet die Seite nicht mehr ab. Fotos bleiben beim schnellen Blättern mit ihrer Vorschau hinterlegt, damit nichts schwarz aufblitzt |
| 26.12.2026 | Dirk | Befunde aus dem gründlichen Test behoben: «Fotos», «Alben» und verschachtelte Alben öffnen beim Zurückkommen und Drehen an der gleichen Stelle. Ein Abgleich hält das Scrollen nicht mehr an, der ausgeblendete Scrollgriff fängt keine Tipps mehr ab. Teilen ohne Ort behält HDR, unverändert Geteiltes von Immich hinterlässt keine Kopie. Vergrösserte Bilder stimmen nach dem Drehen, beim Video fragt die App vor dem Verwerfen, quer bleibt es neben den Reglern sichtbar. Suchtreffer lassen sich durch langes Drücken auswählen. Bei langsamem oder fehlendem Server steht, worauf man wartet oder was fehlt |
| 26.12.2026 | Dirk | Drei Schwächen aus dem Emulator-Test behoben: Nach schnellem Wischen nimmt die App den nächsten Tipp sofort an, vorher ging er rund eine Sekunde lang verloren. Solange Immich noch sucht, steht in der Suche «Sucht auf Immich …» statt «Nichts gefunden». Im Albummenü ist das Symbol bei «Offline speichern» gleich gross wie die anderen |
| 26.12.2026 | Dirk | Neu unter «Allgemein», «Von Immich zeigen»: Mit mir geteilte Fotos lassen sich in «Fotos» ausblenden, Alben von Immich unter «Alben». Die Suche findet beides trotzdem. Sie versteht «mit mir geteilt» und «geteilt von» mit einem Namen, dazu gibt es einen Filter unter «Ausserdem» |
| 26.12.2026 | Dirk | Version 1.12 (Code 18), 1.10 und 1.11 sind übersprungen: Bessere HDR-Anzeige aus der Fassung 1.11 übernommen, sie stammt von der anderen Person. HDR bleibt beim Vergrössern und Verschieben sichtbar, HDR-PNG (HLG und PQ) haben auch in der Übersicht und im Editor die richtigen Farben, Originale von Immich bleiben im Zwischenspeicher, und über mobile Daten lässt sich HDR mit einem Knopf laden. Das Zusatzbild für HDR kommt nicht mehr in die Oberfläche, manche Handys zeigten solche Fotos schwarz. Geblieben sind HEIC und AVIF, die Prüfung, ob der Bildschirm HDR kann, und der Schalter unter «Allgemein». Neu dort: feste Bildschirmhelligkeit bei HDR-Fotos, ab Werk aus. Behoben: Im Infoblatt stand der Text rechts statt neben dem Symbol |
| 26.12.2026 | Dirk | Doppelte Bilder: Ein Knopf unten löscht alles Gewählte aus allen Gruppen zusammen, vorher steht da, wie viel es ist. Bei ähnlichen Bildern lässt sich überall mit einem Tipp nur das beste behalten. Alle Bilder einer Gruppe sind ohne Wischen zu sehen. Seitlich wischen wechselt nur noch zwischen «Fotos» und «Alben» und schliesst keine Alben und Unteransichten mehr |
| 26.12.2026 | Dirk | Lizenz für die App: GPL 3.0. Lizenzhinweise, Bauanleitung und Abschnitt zur Karte für ein öffentliches Repository angepasst. Farbprofile für RAW-Bilder von Fujifilm X-T3, X-T4, X-Pro3 und X100V nach LibRaw 0.22 berichtigt |
| 26.12.2026 | Dirk | Regler im Bildeditor leichter zu bedienen: Waagrecht über das Bild wischen verstellt den gewählten Regler, die Fläche rund um die Skala greift auch, Minus und Plus ändern um einen Schritt. Bei 0 rasten die Regler spürbar ein. Abheben des Fingers und versehentliches Antippen verstellen nichts mehr. Bei «Dicke» und «Grösse» zieht die ganze Zeile. Ziehen ab Minus oder Plus löst die Zurück-Geste nicht aus. Im Querformat sind in den Unteransichten alle Zeilen zu sehen. RAW-Belichtung zeigt nahe 0 nicht mehr «-0,0 EV» |
| 25.12.2026 | Dirk | Version 1.10 (Code 17): Die App meldet neue Versionen über den Fotos, zeigt, was neu ist, und installiert sie nach einer kurzen Rückfrage von Android. Sie holt sie aus den Releases auf GitHub, dafür muss das Repository öffentlich sein. Unter «App-Version» im Menü lässt sich auch von Hand suchen. Bringt Obtainium die Updates, meldet die App selbst keine. Nach dem Schliessen eines Fotos am Bildschirmrand springt die Liste nicht mehr, und nach dem Weiterwischen zu einem Video geht sie jetzt mit |
| 25.12.2026 | Dirk | Version 1.9 (Code 16): Bedienung nach Best Practices überarbeitet. Bildinformationen über ein einziges i oder Hochwischen, unten dafür «Album». Editor mit fünf Gruppen (Zuschnitt, Licht, Farbe, Filter, Werkzeuge) ohne Schieben, auch im Querformat. Suche zeigt beim Öffnen nur noch das zuletzt Gesuchte, alles Weitere steckt im Filterknopf. Menü mit drei Punkten statt blauem Plus, geteilt in Aufräumen und Einstellungen. Auswahl mit Anzahl und X oben. Speicherort als Filterknopf, Rückblicke niedriger, Favoriten und Papierkorb oben unter «Alben». Schriftgrösse des Handys gilt auch in der App, Knöpfe mindestens 48 Punkte. Vergrösserte Bilder sind beim Verschieben überall gleich scharf und gleiten beim Loslassen aus. Nach dem Drehen des Handys stimmt die Übersicht wieder. Beim Bearbeiten von Videos sind Schneiden und Farben getrennt, so bleibt mehr vom Video zu sehen, und Anfang, Ende und neue Länge stehen dabei |
| 25.12.2026 | Dirk | Probelauf der «Freigabe» legt nichts mehr unter «Releases» ab |
| 25.12.2026 | Dirk | Neuer Signaturschlüssel. Der alte bestätigt ihn einmal (`signatur/nachweis.bin`), darum lässt sich die App ohne Deinstallieren über die bisherige installieren |
| 25.12.2026 | Dirk | Ablauf «Freigabe» kann nur den Schlüssel prüfen, ohne etwas zu bauen |
| 25.12.2026 | Dirk | Version 1.8.2 (Code 11): Beim Zoomen im Raster bleibt das Bild unter den Fingern sichtbar, die Liste springt nicht mehr an eine andere Stelle |
| 25.12.2026 | Dirk | Version 1.8.1 (Code 10), nach dem Ausprobieren auf dem Handy: Zoomen im Raster vergrössert nur die Fotos. Antippen zeigt die Leisten auch im vergrösserten Foto. Werkzeugleiste im Editor lässt sich verschieben. Beim ersten Löschen bietet die App an, künftig nicht mehr nachzufragen |
| 25.12.2026 | Dirk | Lizenzhinweise und Lizenztexte für LibRaw, Media3, AndroidX, Kotlin, Guava und den Gradle-Wrapper ergänzt |
| 25.12.2026 | Dirk | GitHub kann die Version zum Verteilen bauen und signieren (Ablauf «Freigabe»), der Schlüssel kommt als Secret dazu |
| 25.12.2026 | Dirk | Version 1.8 (Code 9) zum Verteilen |
| 25.12.2026 | Dirk | Hochladen: Auch nach einem sehr kurzen Upload stehen Zeit und Anzahl gleich richtig in den Einstellungen |
| 25.12.2026 | Dirk | Hochladen: Nach dem Einschalten steht keine alte Fehlermeldung mehr da, die Gesamtzahl stimmt auch, wenn die App mittendrin geschlossen wird, und «Zuletzt hochgeladen» ändert sich nur, wenn wirklich etwas ankam |
| 25.12.2026 | Dirk | Karte: Beim Zoomen mit mehreren Griffen lädt sie keine Zwischenstufen mehr, nach dem Antippen eines Stapels ist sie weiterhin sofort scharf |
| 25.12.2026 | Dirk | Abgleich mit Immich holt nur noch Änderungen statt jedes Mal die ganze Liste, dafür bis alle zwei Minuten. Endgültig Gelöschtes erkennt die App an der Anzahl Bilder. Die ganze Liste kommt nur noch, wenn die Anzahl nicht stimmt, sonst einmal am Tag im WLAN. Stichworte ebenso |
| 25.12.2026 | Dirk | Hochladen sparsamer: Der Merkzettel über hochgeladene Bilder wird je Bild nur um eine Zeile ergänzt statt ganz neu geschrieben, die Anzeige fragt nur noch neu fertige Bilder ab, und ohne erreichbaren Server liest die App keine grossen Dateien mehr für die Prüfsumme |
| 25.12.2026 | Dirk | Karte wird nach dem Zoomen sofort scharf, ohne kurze Wartezeit |
| 25.12.2026 | Dirk | Suche: kein technischer Fehlertext mehr, wenn die Bildsuche in Immich ausgeschaltet ist |
| 25.12.2026 | Dirk | Bildansicht hält weniger grosse Bilder bereit und gibt sie beim Schliessen sofort frei. Suche sagt, wenn Immich nicht erreichbar ist. Schon geladene Kartenteile erscheinen schneller |
| 25.12.2026 | Dirk | Zurück-Taste zeigt im vergrösserten Bild zuerst wieder das ganze Bild. Verständliche Meldungen auch bei Fehlern der Übertragung und bei unlesbaren Antworten |
| 25.12.2026 | Dirk | Karte lädt schneller: grobe Fassung zuerst, dann von der Mitte nach aussen, nichts mehr für Zoomstufen, die nur durchflogen werden, weniger Kartenbilder pro Ausschnitt, ältere Kartenbilder erscheinen sofort |
| 24.12.2026 | Dirk | Kurve im Bildeditor: Ein Punkt lässt sich auch knapp darüber oder darunter anfassen. Fehlende Buchstaben nach sehr langem Gebrauch im Emulator sind noch nicht behoben |
| 24.12.2026 | Dirk | Bildeditor gibt jede Zwischenfläche sofort frei. Vorher sammelten sich pro Runde durch alle Werkzeuge über 50 Flächen an, nach etwa acht Runden fehlten Buchstaben in der App |
| 24.12.2026 | Dirk | Kein Skriptfehler mehr, wenn die Suche sehr schnell nach einem Wechsel auf «Fotos» geöffnet wird |
| 24.12.2026 | Dirk | Doppelte Bilder: bei nur ähnlichen Bildern ist nichts mehr zum Löschen vorausgewählt. Suche: Vorschläge von Immich auf die 40 passendsten begrenzt und so beschriftet |
| 24.12.2026 | Dirk | Bildeditor: Ecken des Zuschnitts lösen nicht mehr die Zurück-Geste aus, Kurvenpunkt durch zweimal Antippen entfernen geht wieder, «Abbrechen» bei mehreren Bildern wirkt schneller, Aufnahmeort sofort am gesicherten Bild, Regler für Kurve und Bereich schneller |
| 24.12.2026 | Dirk | Schnellgriff und Regler im Bildeditor nochmals beschleunigt. Der Bildeditor gibt seinen Speicher beim Schliessen sofort frei |
| 24.12.2026 | Dirk | Doppeltippen vergrössert auch HDR-Fotos, und die Rückfrage beim Löschen nennt alle Bilder, die auf Immich in den Papierkorb kommen |
| 24.12.2026 | Dirk | Ein Video, das ohne Verbindung zu Immich ersetzt wurde, wird dort beim nächsten Abgleich ersetzt. Beim Sichern von Videos bleibt der Aufnahmeort auch erhalten, wenn die Kamera ihn nur im Feld «loci» speichert. Netzfehler stehen ohne technischen Text da |
| 24.12.2026 | Dirk | Scrollen, Schnellgriff und Regler im Bildeditor flüssiger gemacht. Als Serie gelten nur noch Bilder mit echtem Aufnahmedatum, zusammen kopierte Bilder wurden vorher fälschlich gestapelt |
| 24.12.2026 | Dirk | Bildeditor erweitert: Horizont automatisch gerade richten, Perspektive senkrecht und waagrecht, einzelne Farben, Gradationskurve mit Histogramm, Bereiche mit Verlauf, Kreis oder Pinsel, Flecken wegretuschieren, eigene Filter, Vergrössern mit zwei Fingern und derselbe Look für mehrere Bilder («Erstellen», «Gleich bearbeiten») |
| 24.12.2026 | Dirk | Übersicht «Fotos» für sehr viele Bilder beschleunigt: Mit rund 10 000 Bildern öffnet sie sich im Test viermal so schnell und hakt beim Scrollen nicht mehr |
| 24.12.2026 | Dirk | Neu: alte Fotos durch Wischen aufräumen, doppelte Bilder finden, Serienbilder als Stapel, Einzelbild aus einem Video, Diashow je Album, HDR-Fotos in voller Helligkeit (ab Android 14), «Kürzlich hinzugefügt», ähnliche Bilder, Text in Fotos kopieren, Alben nach Regeln, Alben in Alben, Kommentare und Herzen in geteilten Alben, Bilder der anderen in «Fotos» (abschaltbar), Alben offline, Collage und GIF. Der API-Schlüssel braucht dafür zusätzlich die Rechte duplicate, activity und stack |
| 24.12.2026 | Dirk | Neu: Ordner in «Fotos» ausblenden, Bilder je Zeile mit zwei Fingern oder in den Einstellungen ändern, mehrere Bilder durch Ziehen auswählen, ohne Ort und Kameradaten teilen, Dateien umbenennen und in Ordner verschieben, Personen von Immich unter «Alben» |
| 24.12.2026 | Dirk | Bearbeitete Videos lassen sich mit Schnitt und Farben sichern, als Kopie oder anstelle des Originals, das dann in den Papierkorb kommt. Dafür kommt die Bibliothek Media3 von Google dazu |
| 24.12.2026 | Dirk | Bevor «Löschen» ein Bild auch auf Immich entfernt, vergleicht die App die Prüfsumme. Zwei verschiedene Bilder mit gleichem Namen werden so nicht verwechselt |
| 24.12.2026 | Dirk | Bearbeitete Bilder behalten Aufnahmeort, Kameradaten und die richtige Uhrzeit, auch wenn das Original nur auf Immich liegt. Bilder mit abweichender Zeit auf Handy und Immich stehen nicht mehr doppelt in «Fotos» |
| 24.12.2026 | Dirk | Von Immich aufs Handy geladene Bilder stehen nicht mehr doppelt in «Fotos» und behalten ihr Datum |
| 24.12.2026 | Dirk | «Löschen» gilt auf dem Handy und auf Immich, der Papierkorb zeigt beide Orte und fragt vor dem endgültigen Löschen nach. Neu «Speicher freigeben» für Handykopien, die unverändert auf Immich liegen, und ein Hinweis beim Bearbeiten von Videos |
| 23.12.2026 | Dirk | Skriptfehler behoben, der beim Start manchmal im Protokoll stand, weil die Bildschirmränder vor der Seite bereit waren |
| 23.12.2026 | Dirk | Stichworte werden mit den Tags von Immich in beide Richtungen abgeglichen, der API-Schlüssel braucht dafür tag.read, tag.create und tag.asset |
| 23.12.2026 | Dirk | Hochladen macht nach einem Abbruch bei einer Datei mit den übrigen weiter |
| 23.12.2026 | Dirk | Favoriten von Fotos, die auf dem Handy und auf Immich liegen, werden in beide Richtungen abgeglichen |
| 23.12.2026 | Dirk | Automatische Sicherung für Favoriten, Stichworte, App-Alben und Bearbeitungswerte, mit Wiederherstellen unter «Mehr», «Sicherung» |
| 23.12.2026 | Dirk | Verlauf und Regeln für die Zusammenarbeit ergänzt |
| 23.12.2026 | Dirk | Version 1.7 ins Repository übernommen, ohne Signaturschlüssel |

## App bauen
1. Das Repository klonen oder über «Code», «Download ZIP» laden und den Ordner in Android Studio öffnen.
2. Warten, bis «Gradle Sync» fertig ist. Fehlende Teile bietet Android Studio zum Laden an.
3. Handy per USB verbinden und auf «Run» klicken, oder im Menü «Build» die APK erzeugen. Sie liegt danach in `app/build/outputs/apk/debug/`.

### Rechenkern
Der Teil in `kern/` ist in Rust geschrieben, Gradle baut ihn mit. Dafür braucht es:
1. [rustup](https://rustup.rs). Die passende Rust-Version steht in `kern/rust-toolchain.toml`, rustup lädt sie beim ersten Bau selbst.
2. Das NDK, in Android Studio unter «SDK Manager», «SDK Tools», «NDK (Side by side)». Liegt es anderswo, zeigt `ANDROID_NDK_HOME` darauf.

Fehlt etwas davon, entsteht eine Debug-Version ohne Kern, eine Release-Version bricht mit einer Meldung ab. Der erste Bau dauert einige Minuten. Für den Emulator auf einem PC mit `-Pemulator` bauen, sonst fehlt dort der Kern.

Tests: `cargo test` im Ordner `kern/`. Mit einer RAW-Datei in `NACHT_TEST_RAW` läuft auch der Test von der Datei bis zum fertigen Foto.

## Signaturschlüssel
Der Schlüssel und sein Passwort liegen absichtlich nicht im Repository. Zum Ausprobieren braucht es sie nicht, Debug-Versionen signiert Android Studio dann mit einem eigenen Schlüssel. Eine so gebaute App lässt sich aber nicht über die bisherige installieren.

Seit dem 25.12.2026 gibt es einen neuen Schlüssel. Der alte hat den neuen einmal bestätigt, das steht in `signatur/nachweis.bin` (nur öffentliche Angaben). Mit diesem Nachweis lässt sich die App über jede ältere installieren, Favoriten und Alben bleiben erhalten. Danach nimmt das Handy keine Updates mit dem alten Schlüssel mehr an.

Gemeinsame Versionen entstehen darum immer über den Ablauf «Freigabe», der den Nachweis mitgibt. Eine Version aus Android Studio enthält ihn nicht und liesse sich nicht über eine mit dem alten Schlüssel installieren. Den Schlüssel nur auf sicherem Weg weitergeben, nie über das Repository.

Wer trotzdem selbst eine Release-Version signieren will, richtet ihn so ein:
1. `nacht.jks` in den Ordner `app/` legen.
2. `signatur.properties.beispiel` nach `signatur.properties` kopieren und die Passwörter eintragen.

Git ignoriert beide Dateien. Ohne sie wird die Release-Version nicht signiert.

### Von GitHub signieren lassen
Der Ablauf «Freigabe» (`.github/workflows/freigabe.yml`) baut die Version zum Verteilen, signiert sie, prüft Zertifikat und Nachweis und legt die APK unter «Releases» ab. Er läuft nur von Hand auf `main` oder mit einem Tag wie `v1.8`, nie bei Pull Requests. Mit dem Häkchen «Probelauf» liegt die APK sieben Tage beim Lauf unter «Artifacts» und nicht unter «Releases».

Einmal einrichten, unter «Settings», «Environments», `freigabe`: unter «Deployment branches and tags» nur den Zweig `main` und Tags `v*` erlauben. Danach dort unter «Environment secrets»:
1. Schlüssel in die Zwischenablage kopieren, in PowerShell mit dem Pfad zur eigenen Datei: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\Pfad\zu\nacht.jks")) | Set-Clipboard`
2. Secret `NACHT_JKS_BASE64` anlegen und einfügen.
3. Secret `NACHT_PASSWORT` anlegen und das Passwort des Schlüssels einfügen, direkt im Browser und nicht in einem Befehl.
4. Danach etwas anderes kopieren und bei eingeschaltetem Zwischenablageverlauf (Windows-Taste und V) beide Einträge löschen.

Ob beides stimmt, zeigt «Actions», «Freigabe», «Run workflow» mit dem Häkchen «Nur den Schlüssel prüfen»: Das baut nichts und nennt nur den Fingerabdruck.

GitHub zeigt Secrets nie wieder an, darum bleibt eine eigene Kopie des Schlüssels an einem sicheren Ort nötig. Die beiden Secrets gehören nur in die Umgebung, nicht unter «Repository secrets»: Dort könnte jede Person mit Schreibrecht sie mit einem eigenen Ablauf auslesen. Aus der Umgebung bekommen ihn nur Läufe auf `main` und mit Tags `v*`. Arbeiten einmal mehr Leute mit, dort «Required reviewers» einschalten: Dann wartet jede Freigabe auf eine Bestätigung.

Wird je wieder ein neuer Schlüssel nötig: Mit `apksigner rotate --in signatur/nachweis.bin` den bisherigen den neuen bestätigen lassen, dann `FINGERABDRUCK` im Ablauf und die Secrets anpassen. Nie einfach nur den Schlüssel tauschen, sonst müssten alle die App deinstallieren.

Neue Version: `versionCode` und `versionName` in `app/build.gradle` erhöhen, in `app/src/main/assets/neues.txt` ersetzen, was neu ist (eine Zeile je Punkt, die App zeigt es beim Update), in `main` übernehmen, dann «Actions», «Freigabe», «Run workflow».

### Updates in der App
Die App sucht beim Öffnen höchstens alle drei Stunden nach einer neuen Version, ab Version 1.12. Ältere muss man einmal von Hand aktualisieren. Sie nimmt das neueste Release von GitHub, niemand muss etwas einstellen. Solange das Repository privat ist, gibt GitHub ohne Anmeldung nichts heraus, dann meldet die App nichts. Seine Adresse steht nur in `Neuerung.java` (`REPO`).

Wer lieber Obtainium nutzt: dort «App hinzufügen» wählen und die Adresse dieses Repositorys eintragen, die Voreinstellungen passen. Hat Obtainium, F-Droid oder ein ähnlicher Verwalter die App installiert, sucht und meldet sie selbst nichts, unter «App-Version» steht dann, woher die Updates kommen.

Angeboten wird nur eine Version, die zur App gehört, neuer ist und denselben oder einen im Nachweis bestätigten Schlüssel hat.

## Aufbau
- `MainActivity.java`: Fenster, Rechte, Teilen, Zurück-Taste
- `Medien.java`: Bilder lesen, sichern, Papierkorb (MediaStore)
- `Kern.java`, `kern/`: Rechenkern in Rust, entwickelt RAW, liest und schreibt HDR-Fotos (Ultra HDR). `kern/android` ist die Verbindung zu Java
- `Video.java`: Schnitt und Farben in eine neue Videodatei rechnen (Media3)
- `Angaben.java`: Ort und Kameradaten vor dem Teilen entfernen
- `Immich.java`, `Konto.java`, `Hochladen.java`: Server, Einstellungen, Hochladen im Hintergrund
- `Neuerung.java`, `assets/neuerung.js`, `assets/neues.txt`: neue Versionen der App suchen, laden und Android zum Installieren geben
- `Sicherung.java`, `assets/sicherung.js`: Favoriten, Stichworte, Alben und Bearbeitungswerte sichern und wiederherstellen
- `assets/stichworte.js`: Stichworte mit den Tags von Immich abgleichen
- `assets/raster.js`: Bilder je Zeile, Auswählen durch Ziehen
- `assets/ordner.js`, `assets/teilen.js`, `assets/personen.js`: Einstellungen, Umbenennen und Verschieben, Teilen ohne Angaben, Personen von Immich
- `Offline.java`, `assets/offline.js`: Alben von Immich in Bildschirmgrösse auf dem Handy behalten
- `assets/bild.js`: ähnliche Bilder, Text im Bild, Einzelbild aus Video, Diashow
- `Hdr.java`, `HdrBild.java`: HDR-Fotos erkennen und lesen (JPG, HEIC und AVIF mit Zusatzbild, PNG mit HLG oder PQ)
- `HdrSteuerung.java`, `HdrFlaeche.java`, `Helligkeit.java`, `assets/hdr.js`: Android zeichnet das HDR-Foto unter der Oberfläche, ab Android 14
- `assets/aufraeumen.js`: Aufräumen durch Wischen, doppelte Bilder
- `assets/regeln.js`: Alben nach Regeln, Alben in Alben
- `assets/stapel.js`: Serienbilder und Stapel
- `assets/zuzweit.js`: Bilder der anderen, Kommentare
- `assets/editor.js`, `assets/werkzeuge.js`: Bildeditor, weitere Werkzeuge (Perspektive, Farben, Kurve, Bereiche, Retusche, mehrere Bilder)
- `assets/kern.js`: Rechenkern im Bildeditor, Graupunkt, Gainmap fürs Sichern und HDR beim Bearbeiten. `assets/rawdecoder.js` entwickelt RAW ohne Kern und frühere Bearbeitungen
- `assets/collage.js`, `assets/gifwerk.js`: Collage und GIF
- `MiniServer.java`: gibt der Oberfläche Bilder, nur auf 127.0.0.1 und mit Zufallsschlüssel
- `assets/`: Oberfläche, Editor und RAW-Decoder. Farbprofile der Kameras stammen aus LibRaw.
- `assets/lizenzen/`: Lizenz der App, Hinweise und Lizenztexte zu LibRaw und den Bibliotheken, liegen auch in der APK

## Daten
- Originale werden nie verändert. Bearbeitungen liegen in «Pictures/Nacht Galerie», bei Serverbildern als neues Bild auf Immich.
- Der API-Schlüssel liegt im privaten Speicher der App und geht nur an die eingetragene Adresse.
- Favoriten, Stichworte, Alben aus der App und Bearbeitungswerte sichert die App nach jeder Änderung als JSON-Datei in «Documents/Nacht Galerie», je Tag eine, die letzten sieben bleiben. Unter «Mehr», «Sicherung» lässt sie sich auch anderswo speichern und nach einer Neuinstallation oder auf einem neuen Handy wiederherstellen. Bilder werden dabei an Name, Grösse, Zeit und Immich-Kennung erkannt.

## Karte
Die Kartenbilder kommen von tile.openstreetmap.org, die Daten von den [OpenStreetMap-Mitwirkenden](https://www.openstreetmap.org/copyright). Die App lädt nur den sichtbaren Ausschnitt, speichert ihn mindestens sieben Tage und nennt die Quelle auf der Karte. Der Dienst wird von Spenden getragen, garantiert nichts und darf Apps sperren, es gelten seine [Nutzungsregeln](https://operations.osmfoundation.org/policies/tiles/). Wer eine eigene Fassung verteilt, gibt ihr in `Medien.java` eine eigene Kennung und trägt dort bei vielen Nutzern einen eigenen Kartenserver ein.

## Lizenz
Copyright (C) 2026 Die Mitwirkenden der Nacht-Galerie

Die App ist freie Software unter der [GNU General Public License, Version 3](LICENSE). Wer sie weitergibt, auch verändert, muss den Quelltext unter derselben Lizenz mitgeben und die Urheberhinweise stehen lassen. Sie kommt ohne jede Gewährleistung.

Der RAW-Decoder enthält Teile aus LibRaw (LGPL 2.1), der Rechenkern verwendet rawler (LGPL 2.1) und weitere Rust-Bibliotheken unter freien Lizenzen, die übrigen Bibliotheken stehen unter der Apache License 2.0. Einzelheiten stehen in [HINWEISE.txt](app/src/main/assets/lizenzen/HINWEISE.txt).
