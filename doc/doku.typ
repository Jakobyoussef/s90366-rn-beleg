// Dokumentation Beleg Dateitransfer - kompilieren mit: typst compile doku.typ
#let name = "Jakob Youssef Al Najem"
#let snr = "s90366"

#set document(title: "Beleg Dateitransfer", author: name)
#set page(paper: "a4", margin: (x: 2.2cm, y: 2.3cm), numbering: "1")
#set text(lang: "de", size: 10.5pt, font: ("Libertinus Serif", "New Computer Modern"))
#set heading(numbering: "1.1")
#set par(justify: true)
#show raw.where(block: true): set text(size: 8.5pt)
#show raw.where(block: true): block.with(fill: luma(245), inset: 7pt, radius: 3pt, width: 100%)
#show figure.caption: set text(size: 9pt)

#align(center)[
  #v(3cm)
  #text(size: 22pt, weight: "bold")[Beleg Dateitransfer]
  #v(0.3cm)
  #text(size: 14pt)[Rechnernetze / Kommunikationssysteme -- HTW Dresden]
  #v(1.2cm)
  #text(size: 12pt)[#name (#snr)]
  #v(0.3cm)
  #datetime.today().display("[day].[month].[year]")
  #v(2cm)
  #block(width: 80%)[#set align(left)
    UDP-basierter Dateitransfer in Java mit Stop-and-Wait und Go-Back-N nach dem vorgegebenen
    Beleg-Protokoll (Sessionnummer, Paketnummern mod 256, CRC-32C, Big Endian),
    dynamischem Timeout nach TCP sowie Messungen des Durchsatzes und Vergleich mit der Theorie.]
]
#pagebreak()
#outline(indent: auto)
#pagebreak()

= Aufgabe und Überblick

Es wurde ein Client und ein Server zur Übertragung beliebiger Dateien über UDP erstellt.
Der Client wird mit `filetransfer client <host> <port> <datei> [fenster]` gestartet, der Server mit
`filetransfer server <port>`. Fenstergröße 1 (Standard) bedeutet Stop-and-Wait (SW),
Werte von 2 bis 100 Go-Back-N (GBN). Der Server speichert die Datei unter ihrem Namen im aktuellen
Verzeichnis; existiert sie schon, wird an den Basisnamen `1`, `2`, ... angehängt
(`bild.jpg` #sym.arrow `bild1.jpg`).

Die Implementierung folgt dem vorgegebenen Klassenrahmen (ARQ, ARQAbst, SW, Socket, Channel, FT,
FileTransfer, FileCopy, TimeoutCalculation) und ergänzt ihn um die Klasse `GBN`.

= Protokoll

Alle Felder werden in Network-Byte-Order (Big Endian) übertragen; in Java erledigt das
`java.nio.ByteBuffer`, dessen Standard-Byte-Order Big Endian ist.

#figure(
  table(columns: (auto, 1fr), inset: 5pt, align: left,
    [*Paket*], [*Aufbau*],
    [Start (C#sym.arrow S)], [Session (16) | Paketnr 0 (8) | "Start" (5 Byte) | Dateilänge (64) | Namenslänge (16) | Name UTF-8 (1-255 Byte) | CRC-32C ab "Start" (32)],
    [Daten (C#sym.arrow S)], [Session (16) | Paketnr (8), beginnend bei 1, mod 256 | Daten (max. 1400 Byte)],
    [letztes Paket (C#sym.arrow S)], [Session (16) | Paketnr (8) | CRC-32C der Gesamtdatei (32)],
    [ACK (S#sym.arrow C)], [Session (16) | ACK-Nr (8, bei GBN kumulativ) | Fenster-Limit (8) | im letzten ACK: CRC-32C des Servers (32)],
  ),
  caption: [Paketformate (Feldbreiten in Bit)],
)

Der Server erkennt das CRC-Paket daran, dass bereits so viele Bytes empfangen wurden, wie im
Startpaket angekündigt. Die Prüfsumme CRC-32C (Castagnoli, Polynom 0x1EDC6F41) liefert
`java.util.zip.CRC32C`; der Prüfwert für die ASCII-Folge `123456789` ist `0xE3069283`, was mit
einer Testübertragung bestätigt wurde.

= Architektur

== Klassen

#figure(image("diagramme/klassen.svg", height: 20.5cm), caption: [Klassendiagramm (Client und Server nutzen dieselben Klassen)])

- *FileCopy*: Programmeinstieg, wertet die Parameter aus und startet Client (`sendFile`) oder Server
  (`handleConnection`, Endlosschleife über `file_init()`).
- *FileTransfer* (FT): Dateitransferschicht. Client: Startpaket erzeugen, Datei in 1400-Byte-Blöcken
  an die ARQ-Schicht geben, CRC berechnen, Datenrate anzeigen, CRC des Servers vergleichen.
  Server: Startpaket auswerten, Datei anlegen, Daten schreiben (`CheckedOutputStream` mit CRC32C),
  eigene CRC über `data_ind_req(crc)` an das letzte ACK hängen.
- *ARQ / ARQAbst*: Schnittstelle und Basisklasse der Sicherungsschicht. `ARQAbst` enthält Paketaufbau,
  Header-Auswertung und den *Empfänger*, der für SW und GBN identisch ist (nur das erwartete Paket
  wird angenommen, Bestätigung kumulativ).
- *SW*: Sender Stop-and-Wait. *GBN*: Sender Go-Back-N mit Ringpuffer für 256 Pakete.
- *TimeoutCalculation*: dynamischer Retransmission-Timeout nach RFC 6298.
- *Socket / Channel*: UDP-Socket; `Channel` kann Paketverlust und Verzögerung für die
  Senderichtung simulieren (für Tests und Experimente).

Die CRC-Rückgabe vom Server an den Client läuft wie vorgegeben: Der Server übergibt seine CRC in
`data_ind_req(int... values)`, die Werte werden an das ACK angehängt; der Client liest sie mit
`getBackData()`.

== Ablauf

#figure(image("diagramme/sequenz_sw.svg", width: 88%), caption: [Sequenzdiagramm Stop-and-Wait mit verlorenem Datenpaket und verlorenem letzten ACK])

= Zustandsdiagramme

#figure(image("diagramme/zustand_sw_sender.svg", width: 62%), caption: [Sender Stop-and-Wait (Client)])

#figure(image("diagramme/zustand_gbn_sender.svg", width: 62%), caption: [Sender Go-Back-N (Client)])

#figure(image("diagramme/zustand_empfaenger.svg", width: 85%), caption: [Empfänger (Server), gemeinsam für SW und GBN])

= Implementierungsdetails

== Sequenznummern und Fenster
Paketnummern werden mit `(nr + 1) & 0xFF` gerechnet. Beim GBN-Sender wird geprüft, ob ein ACK $k$ im
Fenster liegt: $(k - "base") mod 256 < "outstanding"$. Damit sind alte und doppelte ACKs auch
über den Überlauf hinweg eindeutig, solange das Fenster kleiner als 256 ist (hier max. 100).
Das effektive Fenster ist $min("lokal", "Limit aus dem ACK")$ und wird mit jedem ACK aktualisiert.
Bis zur Bestätigung des Startpakets ist nur ein Paket unterwegs.

== GBN ohne Threads
Der GBN-Sender sendet, solange das Fenster nicht voll ist. Ist es voll (oder ist das letzte Paket
gesendet), wird mit `setSoTimeout(restlicher Timeout)` auf ACKs gewartet; ankommende ACKs puffert das
Betriebssystem. Läuft der Timer des ältesten Pakets ab, werden alle unbestätigten Pakete erneut
gesendet (Go-Back-N). Ein Timer genügt, er wird bei jedem neuen ACK neu gestartet.

== Dynamischer Timeout
Startwert 1 s. Für jedes nicht wiederholte Paket wird die RTT $R$ gemessen (Karn-Algorithmus):
$ "SRTT" = 7/8 dot "SRTT" + 1/8 dot R, quad "RTTVAR" = 3/4 dot "RTTVAR" + 1/4 dot |"SRTT" - R| $
$ "RTO" = "SRTT" + max(G, 4 dot "RTTVAR"), quad G = 10 "ms", quad 20 "ms" <= "RTO" <= 3 "s" $
Bei einem Timeout wird der RTO verdoppelt (Backoff). Abweichend von RFC 6298 wird der Backoff
aufgehoben, sobald wieder ein neues ACK eintrifft; sonst bliebe der Timeout bei hoher Verlustrate
dauerhaft groß, weil nach Karn kaum noch gültige Messwerte entstehen. Nach 10 Wiederholungen
desselben Pakets bricht der Client mit Fehlermeldung ab.

== Server
- Ungültige Startpakete (Paketnr != 0, Kennung fehlt, Längen inkonsistent, CRC falsch) werden ohne
  ACK verworfen; die CRC wird bereits in `checkStart()` geprüft, damit kein fehlerhafter Start
  bestätigt wird.
- Pakete mit falscher Nummer (Duplikate, Lücken bei GBN, wiederholter Start) beantwortet der Server
  mit dem letzten ACK; fremde Sessions werden ignoriert.
- Nachlauf: Nach dem letzten Paket merkt sich der Server Session und letztes ACK. Kommt das CRC-Paket
  erneut (weil das letzte ACK verloren ging), wird das ACK wiederholt -- auch während er schon auf
  den nächsten Client wartet. So blockiert der Nachlauf keine neue Übertragung.
- Kommt 30 s nichts, wird die Sitzung abgebrochen und die Teildatei gelöscht. Ein gültiger Start
  einer neuen Session übernimmt den Server, wenn die alte Sitzung mehr als 3 s inaktiv ist.
- Dateinamen werden auf die erlaubten Zeichen `[a-zA-ZäöüßÄÖÜ0-9_-.]` gefiltert (andere Zeichen
  #sym.arrow `_`), dadurch sind Pfadangaben wie `../` ausgeschlossen.

== Datenratenanzeige
Ein Hintergrund-Thread gibt jede Sekunde Fortschritt, aktuelle und mittlere Datenrate sowie die
Restzeit aus (ähnlich `wget`); am Ende werden Gesamtzeit, Datenrate und Anzahl der
Wiederholungen angezeigt:

```
  42% [========>           ]       84.000  65.1 KB/s  (Mittel 64.9 KB/s)  eta 1s
Gesendet: 200000 Byte in 3.082 s, Datenrate 64.9 KB/s
Wiederholte Pakete: 0, max. Wiederholungen eines Pakets: 0
CRC-32C OK (0x6b0e1f0e) - Datei erfolgreich uebertragen.
```

= Tests

== Funktionstests
Getestet wurden Dateien mit 0, 5 (Bytes 0..4), 9 (`123456789`), 3000 Byte sowie 200 KB bis 10 MB
(Paketnummern-Überlauf), jeweils mit SW und GBN (Fenster 5, 10, 20, 100), ohne Fehlersimulation
und mit Verlust bis 50 % und Verzögerung bis 100 ms in beiden Richtungen. Alle Übertragungen
endeten mit übereinstimmender CRC und bitgleicher Datei (`cmp`).

== Robustheit (korrupte Header, falsche Sequenznummern)
Das Skript `test/robustheit.py` sendet dem Server gezielt fehlerhafte Pakete und testet den Client
gegen einen Fake-Server mit falschen ACKs. Alle 20 Prüfungen entsprechen dem erwarteten Verhalten
des Zustandsautomaten:

#figure(
  table(columns: (1fr, 1fr), inset: 4pt, align: left,
    [*Eingabe*], [*Reaktion (erwartet = beobachtet)*],
    [Start mit falscher CRC / ohne "Start" / Paketnr 1 / 1-Byte-Paket], [ignoriert, kein ACK, bleibt in _Wait for Start_],
    [gültiger Start, danach Start wiederholt], [ACK 0, beim zweiten Mal erneut ACK 0],
    [Datenpaket fremder Session], [ignoriert],
    [Datenpaket mit Nr. 7 statt 1, Paket ohne Nutzdaten], [letztes ACK (0) wiederholt],
    [Datenpaket 1, Duplikat von 1], [ACK 1, Duplikat erneut ACK 1, Datei nicht doppelt],
    [CRC-Paket, danach erneut], [ACK 2 mit Server-CRC, beim zweiten Mal identisches ACK (Nachlauf)],
    [zweite Datei gleichen Namens, Länge 0], [`test1.bin` angelegt],
    [Client: ACK fremder Session, ACK mit falscher Nr.], [ignoriert, korrektes ACK wird abgewartet],
    [Client: erstes Datenpaket verloren], [Timeout, Wiederholung, Erfolg],
    [Client: Server-Limit 1 bei lokalem Fenster 5], [effektives Fenster 1],
    [Client ohne Server], [Abbruch nach 10 Wiederholungen mit Fehlermeldung],
  ),
  caption: [Robustheitstest (`test/robustheit_ergebnis.txt`)],
)

== Big Endian (Wireshark)
Mitschnitt einer Übertragung der 10-Byte-Datei `hallo.txt` (`test/wireshark/transfer.pcap`,
mit Wireshark oder `tcpdump -X` lesbar). UDP-Nutzdaten des Startpakets:

```
2c4b    00   53 74 61 72 74   00 00 00 00 00 00 00 0a   00 09
Session Nr   S  t  a  r  t    Dateilaenge = 10          Namenslaenge = 9

68 61 6c 6c 6f 2e 74 78 74   4f b6 78 0b
h  a  l  l  o  .  t  x  t    CRC-32C
```
Das letzte ACK lautet `2c4b 02 64 e5617803`: Session, ACK 2, Fenster 100, CRC `0xE5617803`.
Die Dateilänge 10 steht im niederwertigsten (letzten) Byte, die Namenslänge als `00 09` --
alle Mehrbytefelder sind also Big Endian.

= Experimente

== Aufbau
Client und Server laufen auf demselben Rechner (Linux, Loopback). Verlust und Verzögerung werden in
`Channel` simuliert: der Client stört den Hinweg, der Server den Rückweg, jeweils mit eigenem Seed.
Die Verzögerung $d$ gilt pro Richtung, also $"RTT" approx 2d$. Jede Messung startet einen neuen
Server und wird mit 3 Seeds wiederholt; die Diagramme zeigen den Mittelwert mit Fehlerbalken
(Minimum/Maximum). Der Durchsatz ist Dateigröße / Zeit vom Senden des Startpakets bis zum Empfang
des letzten ACKs (1 KB = 1000 Byte). Skripte: `test/experimente/run.py` (Messung), `theorie.py`
(Berechnung), `plots.gp` (gnuplot). Ein einzelner Lauf (SW, 40 ms) schlug anfangs fehl, weil der gewählte Serverport im Bereich der ephemeren Ports lag und bereits von einem Client-Socket belegt war; die Serverports liegen seitdem unter 32768 und der Lauf wurde wiederholt.

== Theoretische Berechnung
Mit $L = 1400$ Byte, $n = ceil(F/L)$ Datenpaketen, $"RTT" = 2d + t_0$ ($t_0 approx 0.5$ ms
Verarbeitungszeit, aus der Messung bei $d = 0$) und $q = (1-p_"hin")(1-p_"rueck")$ als Wahrscheinlichkeit,
dass Paket und ACK ankommen:

*Stop-and-Wait.* Pro Paket eine RTT; jeder Fehlversuch kostet einen Timeout, der sich bei
aufeinanderfolgenden Fehlern verdoppelt:
$ W(R) = sum_(k>=1) (1-q)^k dot min(R dot 2^(k-1), 3 "s") $
$ T_"SW" = (n+1)("RTT" + W("RTO")) + "RTT" + W(1 "s"), quad S = F / T $
Ohne Verluste: $S = L / "RTT"$, z.B. $d = 10$ ms: $1400 "B" / 20.5 "ms" approx 68$ KB/s.

*Go-Back-N.* Ohne Verluste können pro RTT $N$ Pakete gesendet werden: $S approx min(N L / "RTT", L / t_0)$,
dazu je eine RTT für Start und CRC-Paket. Mit Verlust $p$ auf dem Hinweg werden pro Runde bis zum
ersten Verlust im Mittel
$ E[k] = sum_(i=1)^N (1-p)^i = (1-p)(1-(1-p)^N) / p $
Pakete zugestellt. Eine Runde ohne Verlust dauert eine RTT, eine mit Verlust zusätzlich einen Timeout
(und weitere, falls das wiederholte Basis-Paket wieder verloren geht). Verluste auf dem Rückweg sind
wegen der kumulativen ACKs weitgehend unschädlich -- nur Start- und CRC-Paket benötigen ihr eigenes ACK.

Für *Selective Repeat* wäre (bei genügend großem Fenster) $S approx (1-p) N L / "RTT"$ zu erwarten,
da nur verlorene Pakete wiederholt werden; SR wurde nicht implementiert.

== Durchsatz über der Verzögerung (ohne Verluste)
#figure(image("../test/experimente/delay.svg", width: 100%), caption: [Durchsatz über der Verzögerung $d$ (0-100 ms)])
Messung und Theorie stimmen sehr gut überein (Abweichung meist unter 5 %). SW erreicht nur
$L / "RTT"$: bei $d = 10$ ms 65 KB/s (Theorie 67 KB/s), bei 100 ms nur noch 6,9 KB/s. GBN mit
$N = 10$ ist fast genau zehnmal so schnell (557 KB/s bzw. 61,6 KB/s), mit $N = 100$ wird bei kleinen
Verzögerungen nicht mehr das Fenster, sondern die Verarbeitung (Java, Kanalsimulation, Start- und
CRC-Paket) zum Engpass: Bei 200 KB sind nur 143 Pakete zu senden, also passt fast die ganze Datei in
ein Fenster, und der Durchsatz wird von 2 RTT für Start und Ende mitbestimmt. Bei $d = 0$ streuen die
Werte stark, weil die Übertragung nur wenige Millisekunden dauert und JIT-Compiler und
Scheduling des Betriebssystems dominieren.

== Durchsatz über der Paketverlustrate ($d = 10$ ms)
#figure(image("../test/experimente/loss.svg", width: 100%), caption: [Durchsatz über der Verlustrate (beide Richtungen gleich)])
Der Durchsatz sinkt bei allen Verfahren stark mit der Verlustrate. Bei SW passt das Modell mit
Backoff gut (z.B. $p = 0.1$: gemessen 40 KB/s, Theorie 43 KB/s). Ab etwa 30 % wird der
exponentielle Backoff entscheidend: Die Wahrscheinlichkeit, dass Paket oder ACK verloren gehen, liegt
bei $1 - 0.7^2 = 51 %$, sodass mehrere Fehlversuche in Folge häufig sind und der Timeout bis auf 3 s
wächst. GBN verliert seinen Vorteil mit wachsender Verlustrate: Schon bei 5 % geht in fast jedem
Fenster von 100 Paketen etwas verloren ($1 - 0.95^100 = 99.4 %$), dann wird das ganze Fenster
wiederholt. Bei hohen Verlustraten ist GBN mit $N = 100$ daher kaum besser als $N = 10$, und beide
nähern sich SW. Das GBN-Modell ist bei hohen Verlustraten pessimistisch (bei 50 %: gemessen etwa 4 KB/s, Theorie
0,5 KB/s), weil es nach jedem Verlust
einen vollen, verdoppelten Timeout annimmt, während in der Messung ein später eintreffendes kumulatives
ACK den Backoff oft früher aufhebt. Die Streuung zwischen den Seeds ist bei Verlusten erwartungsgemäß
groß, da wenige lange Backoff-Phasen die Gesamtzeit dominieren.

== Einfluss der Dateigröße (Startvorgang)
#figure(image("../test/experimente/size.svg", width: 100%), caption: [Durchsatz über der Dateigröße, $d = 10$ ms])
Bei kleinen Dateien dominiert der Verbindungsaufbau: Start- und CRC-Paket kosten je eine RTT, sodass
eine 1-KB-Datei (1 Datenpaket, also 3 RTT) mit SW nur 12 KB/s erreicht (Theorie 16 KB/s, die
Differenz ist die Zeit für das Anlegen der Datei und den noch nicht optimierten JIT-Code beim ersten
Paket). Ab etwa 100 KB erreicht SW praktisch seinen Grenzwert $L / "RTT" approx 66$ KB/s. Für GBN
wirkt der Startvorgang länger, da hier $ceil(n/N)$ Runden plus 2 RTT anfallen: Erst wenn die Datei
deutlich mehr als ein Fenster umfasst, nähert sich der Durchsatz dem Grenzwert $N L / "RTT"$.
Bei $N = 100$ wird der Grenzwert von der Verarbeitungsgeschwindigkeit bestimmt. Hier liegt die
Messung bei großen Dateien deutlich über der Theorie (6,5 MB/s statt 2,8 MB/s): Die angenommene
Verarbeitungszeit $t_0 = 0.5$ ms stammt aus der kurzen 200-KB-Messung, bei der der Java-Code noch
weitgehend interpretiert läuft. Nach dem JIT-Übersetzen sinkt die Zeit je Paket auf etwa 0,2 ms.

== Asymmetrische Störungen
#figure(image("../test/experimente/asym.svg", width: 100%), caption: [Verluste nur auf dem Hinweg bzw. nur auf dem Rückweg])
Bei SW ist es gleichgültig, ob das Datenpaket oder das ACK verloren geht: Beides führt zum selben
Timeout und zur Wiederholung, die Kurven für Hin- und Rückweg liegen daher innerhalb der Streuung
aufeinander. Bei GBN dagegen sind Verluste auf dem Rückweg fast wirkungslos (N = 10: 516 KB/s bei
30 % ACK-Verlust gegenüber 557 KB/s ohne Verlust), weil jedes spätere ACK kumulativ alle vorherigen
Pakete bestätigt. Nur das ACK auf Start- und CRC-Paket muss selbst ankommen. Verluste auf dem Hinweg
treffen GBN dagegen hart, da jeweils das ganze Fenster ab dem verlorenen Paket wiederholt wird
(N = 10 bei 10 %: 128 KB/s).

== Starrer gegen dynamischen Timeout
Übertragung von 500 KB bei 10 % Verlust in beiden Richtungen und $d = 10$ ms (je 3 Messungen):

#figure(
  table(columns: 4, inset: 5pt, align: (left, right, right, right),
    [*Verfahren*], [*dynamischer RTO*], [*starrer RTO = 1 s*], [*Faktor*],
    [SW], [43,3 KB/s (Theorie 45,4)], [5,2 KB/s (Theorie 5,5)], [8,4],
    [GBN, N = 10], [152 KB/s (Theorie 141)], [11,4 KB/s (Theorie 9,8)], [13],
  ),
  caption: [Starrer gegen dynamischen Timeout],
)

Mit dem starren Timeout von 1 s kostet jeder Verlust 1 s, obwohl die RTT nur 20 ms beträgt; der
dynamische Timeout liegt dagegen bei etwa 30 ms. Die Übertragung dauert mit starrem Timeout rund
100 s statt 12 s. Bei GBN ist der Unterschied noch größer, weil nach jedem Timeout ohnehin das
ganze Fenster wiederholt wird -- die Wartezeit ist dann der einzige Kostenfaktor.

= Protocol Buffers

Die Datei `proto/dateitransfer.proto` beschreibt ein eigenes, auf dem Beleg-Protokoll aufbauendes
Protokoll. Jedes Datagramm ist eine Nachricht `Packet` mit Session, Sequenznummer und einem
`oneof` aus `Start`, `Data`, `Finish`, `Ack` und `Error`. Gegenüber dem Beleg-Protokoll:

- Session- und Sequenznummer sind 32 Bit breit (Varint), es gibt keinen Überlauf bei 256 und
  damit keine Einschränkung der Fenstergröße auf < 256.
- Das Startpaket handelt ARQ-Verfahren, Fenster, Paketgröße, Prüfsummenverfahren und
  Protokollversion aus; durch die Feldnummern können später Felder ergänzt werden, ohne alte
  Implementierungen zu brechen (Vorwärts-/Rückwärtskompatibilität).
- Eine `Error`-Nachricht erlaubt dem Server, den Client über Probleme zu informieren (Datei zu groß,
  Name ungültig, belegt), statt nur zu schweigen.
- `Ack` kann optional eine SACK-Liste für Selective Repeat enthalten.
- Die Byte-Reihenfolge regelt das Protobuf-Wire-Format; eine CRC über das Startpaket ist nicht
  vorgesehen, man sollte sich aber auf die UDP-Prüfsumme verlassen oder ein `fixed32`-Feld ergänzen.

Die Datei wurde mit `protoc --java_out=proto/java dateitransfer.proto` (protoc 3.21.12) zu
`DateitransferProto.java` übersetzt; die erzeugten Klassen benötigen `protobuf-java` und sind daher
nicht Teil von `make.sh`.

= Probleme, Limitierungen und Verbesserungsvorschläge

- *8-Bit-Paketnummer*: begrenzt das GBN-Fenster auf 255 und macht verspätete Duplikate nach einem
  Überlauf (256 Pakete später) theoretisch mehrdeutig. Eine 16- oder 32-Bit-Nummer wäre robuster.
- *Erkennung des CRC-Pakets über die Dateilänge*: funktioniert, ist aber implizit; ein Typ-Feld im
  Header wäre einfacher und weniger fehleranfällig.
- *Keine Fehlermeldung vom Server*: Ist die Datei nicht anlegbar oder der Server belegt, kann er das
  nicht mitteilen; der Client läuft in den Timeout.
- *Startpaket mit 1 s Timeout*: Bei Verlust des Startpakets oder seines ACKs kostet jeder Versuch
  mindestens 1 s, das dominiert bei kleinen Dateien.
- *GBN bei hohen Verlustraten*: Jeder Verlust wiederholt das ganze Fenster; Selective Repeat oder
  Fast Retransmit (bei 3 doppelten ACKs) würden den Durchsatz deutlich erhöhen.
- *Maximal 10 Wiederholungen*: Bei 40-50 % Verlust in beiden Richtungen ist die Wahrscheinlichkeit
  für 11 Fehlversuche in Folge pro Paket mehrere Prozent, d.h. größere Dateien brechen fast sicher
  ab. Für die Experimente wurde die Grenze daher mit `-Dft.maxRetries=100` erhöht.
- *Server nur für einen Client*: Mehrere Sitzungen parallel wären über eine Tabelle Session #sym.arrow
  Zustand leicht möglich.
- Die Verlustsimulation im eigenen `Channel` stört nur die Senderichtung; ein externer ChannelProxy
  (wie im Labor) kann zusätzlich Reihenfolgevertauschungen erzeugen, die der Empfänger durch die
  Sequenznummernpruefung ebenfalls korrekt behandelt.

= Nutzung von KI
Bei der Erstellung dieses Belegs wurde KI ausschließlich zur Unterstützung bei der Erstellung und Gestaltung
von Bildern und Zeichnungen sowie zur Erklärung von Skripten und zur Korrektur der deutschen
Rechtschreibung und Grammatik verwendet. Die technischen Inhalte und die Umsetzung des Projekts wurden
selbst bearbeitet.

= Lernportfolio

_Dieser Abschnitt wird nicht bewertet und sollte in eigenen Worten geschrieben werden:
Entwicklungsschritte, Probleme (z.B. Überlauf der Paketnummer, Timeout-Backoff bei hoher
Verlustrate, belegte Ports bei den Messungen), was gelernt wurde._
