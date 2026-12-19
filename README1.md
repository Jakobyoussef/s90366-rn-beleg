Jakob Youssef Alnajem

# Beleg Dateitransfer (Rechnernetze/Kommunikationssysteme) - s90366

Dateitransfer ueber UDP in Java mit Stop-and-Wait und Go-Back-N nach dem
vorgegebenen Beleg-Protokoll (Startpaket mit CRC-32C, Sessionnummer,
Paketnummern mod 256, Big Endian, CRC-32C der Gesamtdatei im letzten ACK).

## Bauen und Starten

    ./make.sh                                   # compiliert src/*.java nach bin/
    ./filetransfer server <port>                # Server, speichert im aktuellen Verzeichnis
    ./filetransfer client <host> <port> <datei> [fenster 1-100]

Fenster 1 (oder kein Wert) = Stop-and-Wait, Fenster > 1 = Go-Back-N.
Das Skript funktioniert auch aus dem uebergeordneten Verzeichnis
(`./s90366/filetransfer client localhost 3333 test/dresden.jpg`), die Datei
wird immer im aktuellen Verzeichnis gespeichert.

Optionale Testparameter (System-Properties ueber die Umgebungsvariable FT_OPTS):

    FT_OPTS="-Dft.loss=0.1 -Dft.delay=10 -Dft.seed=1" ./filetransfer server 3333

| Property           | Bedeutung                                               | Standard |
|--------------------|---------------------------------------------------------|----------|
| ft.loss            | simulierte Verlustrate der Senderichtung (0..1)         | 0        |
| ft.delay           | simulierte Verzoegerung der Senderichtung in ms         | 0        |
| ft.seed            | Seed des Zufallsgenerators fuer die Verlustsimulation   | Zufall   |
| ft.fixedRto        | starrer Timeout in ms statt dynamischer Berechnung      | dynamisch|
| ft.maxRetries      | maximale Wiederholungen eines Pakets                    | 10       |
| ft.serverWindow    | vom Server im ACK vorgegebenes Fenster-Limit (1-255)    | 100      |
| ft.sessionTimeout  | Server: Abbruch einer Sitzung ohne Daten (ms)           | 30000    |
| ft.debug           | Debug-Ausgaben auf stderr                               | false    |

## Funktionalitaet

Funktioniert:

* Client und Server nach Beleg-Protokoll, CRC-32C (Pruefwert "123456789" = 0xE3069283)
* Stop-and-Wait (Klasse `SW`) und Go-Back-N (Klasse `GBN`, Fenster 1-100,
  effektives Fenster = min(lokal, Server-Limit aus dem ACK))
* Paketnummern-Ueberlauf ueber 255 (getestet mit Dateien bis 10 MB)
* dynamischer Timeout nach TCP (RFC 6298: SRTT/RTTVAR, Karn, exponentieller Backoff),
  Startwert 1 s, max. 10 Wiederholungen, danach Abbruch mit Fehlermeldung
* Server: Nachlaufphase (verlorenes letztes ACK wird erneut gesendet),
  Sitzungs-Timeout, Namenskonflikt -> `name1.ext`, `name2.ext`, ...
* leere Dateien, Dateinamen mit Umlauten, ungueltige Zeichen werden durch `_` ersetzt
* Datenratenanzeige am Client jede Sekunde (aktuell und Mittelwert, wie wget) und am Ende
* Server laeuft nach jeder Uebertragung weiter und wartet auf den naechsten Client

Funktioniert nicht / Einschraenkungen:

* Server bedient nur einen Client gleichzeitig (andere Sitzungen werden ignoriert,
  bis die aktuelle Sitzung beendet oder 3 s inaktiv ist)
* Kein Selective Repeat, kein Fast Retransmit

## Testergebnisse

| Szenario                                              | Ergebnis |
|-------------------------------------------------------|----------|
| eigener Client + Server ohne Fehlersimulation         | funktioniert (lokal, SW und GBN, 0 Byte bis 10 MB, CRC OK) |
| eigener Client + Server mit Fehlersimulation          | funktioniert (lokal, Verlust 10-50 %, Verzoegerung 0-100 ms, beide Richtungen, CRC OK) |
| eigener Client + Server ueber Hochschulproxy (3341)   | funktioniert (17.12.2026, VPN, eigener Server Port 3400, README.md 4194 Byte, GBN Fenster 10, 4 Wiederholungen, CRC OK) |
| eigener Client + Hochschulserver ohne Fehler (3333)   | funktioniert (17.12.2026, VPN, GBN Fenster 10, 0 Wiederholungen, CRC OK) |
| eigener Client + Hochschulserver mit Fehlern (3340)   | funktioniert (17.12.2026, VPN, GBN Fenster 10, Verlust/Delay durch ChannelProxy, CRC OK) |

Robustheitstest (korrupte Header, falsche CRC, fremde Session, falsche
Sequenznummern, verlorenes letztes ACK): `python3 test/robustheit.py filetransfer`
-> 20/20 Tests bestanden (siehe `test/robustheit_ergebnis.txt`).

## Verzeichnisse

* `src/` Quellcode, `bin/` Klassen
* `doc/` Dokumentation (`doku.pdf`, Typst-Quelle, Diagramme, Messdaten)
* `proto/` Protocol-Buffers-Protokoll `dateitransfer.proto` und die erzeugten Java-Klassen
* `test/` Robustheitstest, Experimente (Skripte, Messdaten, gnuplot), Wireshark-Mitschnitt
