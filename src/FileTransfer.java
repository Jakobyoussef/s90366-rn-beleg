import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32C;
import java.util.zip.CheckedOutputStream;

/**
 * Dateitransferschicht. Client: Startpaket, Datenpakete, CRC-Paket.
 * Server: Startpaket auswerten, Datei schreiben, CRC pruefen und per ACK zurueckgeben.
 *
 * Startpaket-Nutzdaten (nach Session und Paketnummer, alles Big Endian):
 * | "Start" (5 Byte) | Dateilaenge (64) | Namenslaenge (16) | Name (UTF-8) | CRC-32C (32) |
 */
public class FileTransfer implements FT {
    static final String VERSION = "Dateitransfer 1.0 (Stop-and-Wait / Go-Back-N, CRC-32C)";
    static final long MAX_FILE_LENGTH = 1L << 40; // 1 TB

    private final Socket socket;
    private ARQ myARQ;
    private String fileName;
    private byte windowSize = 1;
    private final String dir;

    // Server-Zustand fuer die aktuelle Uebertragung
    private File outFile;
    private long fileLength;
    private CRC32C crc;

    // Statistik / Anzeige
    private volatile long bytesSent;
    private long totalBytes;
    private long startNanos;

    /** Server-Konstruktor: Dateien werden in dir gespeichert. */
    public FileTransfer(Socket socket, String dir) {
        this.socket = socket;
        this.dir = dir;
        this.myARQ = new SW(socket);
    }

    /** Client-Konstruktor. */
    public FileTransfer(String host, Socket socket, String fileName, byte windowSize) {
        this.socket = socket;
        this.fileName = fileName;
        this.windowSize = windowSize;
        this.dir = ".";
    }

    // =====================================================================
    // Client
    // =====================================================================

    @Override
    public boolean file_req() {
        printVersion();
        File f = new File(fileName);
        if (!f.isFile() || !f.canRead()) {
            System.err.println("Datei nicht lesbar: " + fileName);
            return false;
        }
        totalBytes = f.length();
        if (totalBytes > MAX_FILE_LENGTH) {
            System.err.println("Datei zu gross (max. 1 TB)");
            return false;
        }
        int w = windowSize & 0xFF;
        myARQ = w > 1 ? new GBN(socket, w) : new SW(socket);
        String sendName = sanitizeName(f.getName());
        System.out.println("Sende '" + f.getPath() + "' als '" + sendName + "' (" + totalBytes + " Byte) an "
                + socket.getRemote() + ", Protokoll " + (w > 1 ? "Go-Back-N, Fenster " + w : "Stop-and-Wait")
                + ", Session " + ((ARQAbst) myARQ).getSessionID());

        byte[] start = generateStartPacket(sendName, totalBytes);
        startNanos = System.nanoTime();
        if (!myARQ.data_req(start, start.length, true)) {
            System.err.println("Server antwortet nicht auf das Startpaket.");
            return false;
        }
        if (w > 1 && myARQ instanceof GBN) {
            System.out.println("Server-Limit akzeptiert, effektives Fenster: " + ((GBN) myARQ).getWindow());
        }

        CRC32C fileCrc = new CRC32C();
        Thread progress = startProgressThread();
        boolean ok = true;
        try (InputStream in = new FileInputStream(f)) {
            int mtu = myARQ.getMTU();
            long remaining = totalBytes;
            while (remaining > 0) {
                byte[] buf = new byte[mtu]; // neues Array, da GBN die Pakete puffert
                int n = in.readNBytes(buf, 0, (int) Math.min(mtu, remaining));
                if (n <= 0) {
                    System.err.println("Datei wurde waehrend der Uebertragung verkuerzt.");
                    ok = false;
                    break;
                }
                fileCrc.update(buf, 0, n);
                if (!myARQ.data_req(buf, n, false)) {
                    ok = false;
                    break;
                }
                remaining -= n;
                bytesSent += n;
            }
            if (ok) {
                byte[] crcPacket = ByteBuffer.allocate(4).putInt((int) fileCrc.getValue()).array();
                ok = myARQ.data_req(crcPacket, 4, true);
            }
        } catch (IOException e) {
            System.err.println("Fehler beim Lesen der Datei: " + e.getMessage());
            ok = false;
        }
        progress.interrupt();
        try {
            progress.join();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        if (!ok) {
            System.err.println("Uebertragung abgebrochen.");
            return false;
        }
        printTime(true);
        boolean crcOk = printCRC(ByteBuffer.allocate(4).putInt((int) fileCrc.getValue()).array());
        return crcOk;
    }

    /** Erzeugt die Nutzdaten des Startpakets (ab Kennung "Start", inkl. CRC). */
    private byte[] generateStartPacket(String name, long length) {
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(5 + 8 + 2 + nameBytes.length + 4);
        b.put(ARQAbst.START_ID);
        b.putLong(length);
        b.putShort((short) nameBytes.length);
        b.put(nameBytes);
        CRC32C c = new CRC32C();
        c.update(b.array(), 0, b.position());
        b.putInt((int) c.getValue());
        return b.array();
    }

    /** Vergleicht die eigene CRC mit der vom Server im letzten ACK. */
    private boolean printCRC(byte[] ownCrc) {
        int own = ByteBuffer.wrap(ownCrc).getInt();
        ARQAbst a = (ARQAbst) myARQ;
        if (!a.isBackDataValid()) {
            System.out.println("FEHLER: Server hat keine CRC im letzten ACK gesendet.");
            return false;
        }
        int server = myARQ.getBackData();
        if (own == server) {
            System.out.printf("CRC-32C OK (0x%08x) - Datei erfolgreich uebertragen.%n", own);
            return true;
        }
        System.out.printf("FEHLER: CRC stimmt nicht ueberein (Client 0x%08x, Server 0x%08x)%n", own, server);
        return false;
    }

    private void printTime(boolean client) {
        double sec = (System.nanoTime() - startNanos) / 1e9;
        long bytes = client ? totalBytes : fileLength;
        String rate = formatRate(sec > 0 ? bytes / sec : 0);
        System.out.printf(Locale.ROOT, "%n%s %d Byte in %.3f s, Datenrate %s%n",
                client ? "Gesendet:" : "Empfangen:", bytes, sec, rate);
        if (client) {
            System.out.printf(Locale.ROOT, "Wiederholte Pakete: %d, max. Wiederholungen eines Pakets: %d%n",
                    myARQ.getRetransmissionCounter(), myARQ.getRetryCounterStat());
            // maschinenlesbare Zeile fuer die Experimente
            System.out.printf(Locale.ROOT, "RESULT bytes=%d seconds=%.6f rate_kBps=%.3f retrans=%d%n",
                    bytes, sec, sec > 0 ? bytes / sec / 1000 : 0, myARQ.getRetransmissionCounter());
        }
    }

    /** Fortschrittsanzeige im Stil von wget, einmal pro Sekunde. */
    private Thread startProgressThread() {
        Thread t = new Thread(() -> {
            long lastBytes = 0;
            long lastTime = System.nanoTime();
            boolean tty = System.console() != null;
            try {
                while (true) {
                    Thread.sleep(1000);
                    long now = System.nanoTime();
                    long b = bytesSent;
                    double cur = (b - lastBytes) / ((now - lastTime) / 1e9);
                    double avg = b / ((now - startNanos) / 1e9);
                    lastBytes = b;
                    lastTime = now;
                    int pct = totalBytes == 0 ? 100 : (int) (100 * b / totalBytes);
                    int bar = pct / 5;
                    StringBuilder sb = new StringBuilder();
                    sb.append(String.format(Locale.ROOT, "%3d%% [", pct));
                    for (int i = 0; i < 20; i++) {
                        sb.append(i < bar ? '=' : (i == bar ? '>' : ' '));
                    }
                    long eta = avg > 0 ? (long) ((totalBytes - b) / avg) : -1;
                    sb.append(String.format(Locale.ROOT, "] %,12d  %s  (Mittel %s)  eta %s",
                            b, formatRate(cur), formatRate(avg), eta < 0 ? "?" : eta + "s"));
                    if (tty) {
                        System.out.print("\r" + sb);
                    } else {
                        System.out.println(sb);
                    }
                }
            } catch (InterruptedException e) {
                // Ende der Uebertragung
            }
        }, "progress");
        t.setDaemon(true);
        t.start();
        return t;
    }

    static String formatRate(double bytesPerSec) {
        if (bytesPerSec >= 1e6) {
            return String.format(Locale.ROOT, "%.2f MB/s", bytesPerSec / 1e6);
        }
        if (bytesPerSec >= 1e3) {
            return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSec / 1e3);
        }
        return String.format(Locale.ROOT, "%.0f B/s", bytesPerSec);
    }

    /** Erlaubte Zeichen: [a-zA-ZäöüßÄÖÜ0-9_-.], alles andere wird durch '_' ersetzt. */
    static String sanitizeName(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "äöüßÄÖÜ_-.".indexOf(c) >= 0;
            sb.append(ok ? c : '_');
        }
        String s = sb.toString();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) {
            s = "datei" + s.replace('.', '_');
        }
        // max. 255 Byte UTF-8
        while (s.getBytes(StandardCharsets.UTF_8).length > 255) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // =====================================================================
    // Server
    // =====================================================================

    @Override
    public boolean file_init() {
        System.out.println("Warte auf Startpaket ...");
        byte[] start = myARQ.data_ind_req();
        if (start == null || !readStartPacket(start)) {
            myARQ.closeConnection();
            return false;
        }
        startNanos = System.nanoTime();
        CheckedOutputStream out;
        try {
            out = setFileOut();
        } catch (IOException e) {
            System.err.println("Datei kann nicht angelegt werden: " + e.getMessage());
            myARQ.closeConnection();
            return false;
        }
        boolean ok;
        try {
            ok = getDataFromArq(myARQ, out);
        } finally {
            try {
                out.close();
            } catch (IOException e) {
                ok = false;
            }
        }
        myARQ.closeConnection();
        if (!ok) {
            System.err.println("Uebertragung abgebrochen, unvollstaendige Datei geloescht: " + outFile.getName());
            outFile.delete();
        }
        return ok;
    }

    /** Wertet die Nutzdaten des Startpakets aus (CRC wurde in ARQ geprueft). */
    private boolean readStartPacket(byte[] data) {
        ByteBuffer b = ByteBuffer.wrap(data);
        b.position(5);
        fileLength = b.getLong();
        int nameLen = b.getShort() & 0xFFFF;
        byte[] nameBytes = new byte[nameLen];
        b.get(nameBytes);
        if (fileLength < 0 || fileLength > MAX_FILE_LENGTH) {
            System.err.println("Ungueltige Dateilaenge: " + fileLength);
            return false;
        }
        String received = new String(nameBytes, StandardCharsets.UTF_8);
        fileName = sanitizeName(received);
        System.out.println("Startpaket: Datei '" + received + "', " + fileLength + " Byte, Session "
                + ((ARQAbst) myARQ).getSessionID());
        return true;
    }

    /** Legt die Zieldatei an; existiert sie, wird "1", "2", ... an den Basisnamen gehaengt. */
    private CheckedOutputStream setFileOut() throws IOException {
        String base = fileName;
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            base = fileName.substring(0, dot);
            ext = fileName.substring(dot);
        }
        File f = new File(dir, fileName);
        for (int i = 1; !f.createNewFile(); i++) {
            f = new File(dir, base + i + ext);
        }
        outFile = f;
        System.out.println("Speichere als " + f.getPath());
        crc = new CRC32C();
        return new CheckedOutputStream(new BufferedOutputStream(new FileOutputStream(f), 1 << 16), crc);
    }

    /** Empfaengt die Daten und das abschliessende CRC-Paket. */
    private boolean getDataFromArq(ARQ arq, CheckedOutputStream out) {
        long received = 0;
        try {
            while (received < fileLength) {
                byte[] d = arq.data_ind_req();
                if (d == null) {
                    return false;
                }
                int n = (int) Math.min(d.length, fileLength - received);
                out.write(d, 0, n);
                received += n;
            }
            out.flush();
            int ownCrc = (int) crc.getValue();
            // naechstes Paket ist das CRC-Paket, im ACK wird die eigene CRC zurueckgesendet
            byte[] crcData = arq.data_ind_req(ownCrc);
            if (crcData == null) {
                return false;
            }
            printTime(false);
            if (crcData.length != 4) {
                System.err.println("CRC-Paket hat falsche Laenge: " + crcData.length);
                return false;
            }
            int clientCrc = ByteBuffer.wrap(crcData).getInt();
            if (clientCrc == ownCrc) {
                System.out.printf("CRC-32C OK (0x%08x), Datei gespeichert: %s%n", ownCrc, outFile.getPath());
                return true;
            }
            System.out.printf("FEHLER: CRC Client 0x%08x != Server 0x%08x%n", clientCrc, ownCrc);
            return false;
        } catch (IOException e) {
            System.err.println("Fehler beim Schreiben: " + e.getMessage());
            return false;
        }
    }

    private void printVersion() {
        System.out.println(VERSION);
    }

    static void printServerVersion() {
        System.out.println(VERSION);
    }
}
