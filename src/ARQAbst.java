import java.io.IOException;
import java.net.DatagramPacket;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.zip.CRC32C;

/**
 * Gemeinsame Basis fuer SW und GBN.
 * Enthaelt den Paketaufbau (Big Endian), die Auswertung der Header sowie den
 * Empfaenger (Server), der fuer SW und GBN identisch ist: Es wird nur das
 * erwartete Paket angenommen und kumulativ bestaetigt.
 *
 * Datenpaket:  | Session (16) | Paketnr (8) | Daten ...        |
 * ACK:         | Session (16) | ACK-Nr (8)  | Fenster (8) | [CRC (32)] |
 */
public abstract class ARQAbst implements ARQ {
    /** maximale Nutzdaten je Paket */
    public static final int DEFAULT_MTU = 1400;
    static final int HEADER = 3;
    static final int ACK_LEN = 4;
    static final byte[] START_ID = "Start".getBytes(StandardCharsets.US_ASCII);
    /** Wartezeit des Servers auf das naechste Paket */
    static final int SESSION_TIMEOUT_MS = Integer.getInteger("ft.sessionTimeout", 30000);
    /** Nach dieser Ruhezeit darf eine neue Sitzung eine haengende ersetzen */
    static final int TAKEOVER_IDLE_MS = 3000;
    static final int MAX_RETRIES = Integer.getInteger("ft.maxRetries", 10);

    protected final Socket socket;
    protected int MTU = DEFAULT_MTU;
    protected int retransmissionCounter;   // Anzahl wiederholt gesendeter Pakete
    protected int retryCounterStat;        // max. Wiederholungen eines Pakets
    protected int backData;                // Zusatzdaten aus dem letzten ACK (CRC)
    protected boolean backDataValid;

    // ---- Sender ----
    protected int sessionID;
    protected int seqNr;                   // naechste Paketnummer (mod 256)

    // ---- Empfaenger ----
    private enum RxState { WAIT_FOR_START, WAIT_FOR_DATA }

    private RxState rxState = RxState.WAIT_FOR_START;
    private int expectedNr;
    private byte[] lastAck;
    private SocketAddress peer;
    private long lastActivity;
    private DatagramPacket pendingStart;   // Start einer neuen Sitzung (Uebernahme)
    private int finishedSession = -1;      // Nachlauf: letzte beendete Sitzung
    private byte[] finishedAck;
    protected int serverWindow = Integer.getInteger("ft.serverWindow", 100);

    public ARQAbst(Socket socket) {
        this.socket = socket;
        this.sessionID = new Random().nextInt(1 << 16);
    }

    public ARQAbst(Socket socket, int mtu) {
        this(socket);
        this.MTU = mtu;
    }

    // ------------------------------------------------------------------
    // Paketaufbau / -auswertung
    // ------------------------------------------------------------------

    /** Datenpaket mit aktueller Session- und Paketnummer erzeugen. */
    protected byte[] generateDataPacket(byte[] data, int len) {
        ByteBuffer b = ByteBuffer.allocate(HEADER + len); // Big Endian
        b.putShort((short) sessionID);
        b.put((byte) seqNr);
        b.put(data, 0, len);
        return b.array();
    }

    /** ACK-Paket fuer die Paketnummer nr erzeugen (ohne Zusatzdaten). */
    byte[] generateAckPacket(int nr) {
        return generateAckPacket(nr, new int[0]);
    }

    byte[] generateAckPacket(int nr, int[] values) {
        ByteBuffer b = ByteBuffer.allocate(ACK_LEN + 4 * values.length);
        b.putShort((short) sessionID);
        b.put((byte) nr);
        b.put((byte) Math.max(1, Math.min(255, serverWindow)));
        for (int v : values) {
            b.putInt(v);
        }
        return b.array();
    }

    protected int getSessionID(DatagramPacket p) {
        if (p.getLength() < 2) {
            return -1;
        }
        return ByteBuffer.wrap(p.getData(), p.getOffset(), 2).getShort() & 0xFFFF;
    }

    protected int getPacketNr(DatagramPacket p) {
        if (p.getLength() < 3) {
            return -1;
        }
        return p.getData()[p.getOffset() + 2] & 0xFF;
    }

    /** Fenstergroesse aus einem ACK (Flusskontrolle). */
    protected int getAckWindow(DatagramPacket p) {
        return p.getData()[p.getOffset() + 3] & 0xFF;
    }

    /** Zusatzdaten (CRC) aus dem ACK uebernehmen. */
    protected void getAckData(DatagramPacket p) {
        if (p.getLength() >= ACK_LEN + 4) {
            backData = ByteBuffer.wrap(p.getData(), p.getOffset() + ACK_LEN, 4).getInt();
            backDataValid = true;
        }
    }

    /** Nutzdaten (ab Byte 3) aus einem Paket kopieren. */
    protected static byte[] extractData(DatagramPacket p, int offset) {
        byte[] d = new byte[p.getLength() - offset];
        System.arraycopy(p.getData(), p.getOffset() + offset, d, 0, d.length);
        return d;
    }

    /**
     * Prueft, ob es sich um ein gueltiges Startpaket handelt:
     * Paketnr 0, Kennung "Start", konsistente Laengen und korrekte CRC-32C.
     */
    boolean checkStart(DatagramPacket p) {
        int len = p.getLength();
        byte[] d = p.getData();
        int o = p.getOffset();
        // 3 Header + 5 Start + 8 Laenge + 2 Namenslaenge + >=1 Name + 4 CRC
        if (len < 3 + 5 + 8 + 2 + 1 + 4 || getPacketNr(p) != 0) {
            return false;
        }
        for (int i = 0; i < START_ID.length; i++) {
            if (d[o + 3 + i] != START_ID[i]) {
                return false;
            }
        }
        ByteBuffer b = ByteBuffer.wrap(d, o, len);
        b.position(o + 3 + 5);
        long fileLen = b.getLong();
        int nameLen = b.getShort() & 0xFFFF;
        if (fileLen < 0 || nameLen < 1 || nameLen > 255 || len != 3 + 5 + 8 + 2 + nameLen + 4) {
            return false;
        }
        CRC32C crc = new CRC32C();
        crc.update(d, o + 3, len - 3 - 4);
        int sent = ByteBuffer.wrap(d, o + len - 4, 4).getInt();
        return (int) crc.getValue() == sent;
    }

    // ------------------------------------------------------------------
    // Empfaenger (Server) - gemeinsam fuer SW und GBN
    // ------------------------------------------------------------------

    void sendAck(int nr) {
        sendAck(generateAckPacket(nr));
    }

    private void sendAck(byte[] ack) {
        lastAck = ack;
        try {
            socket.sendPacket(ack, peer);
        } catch (IOException e) {
            Log.debug("ACK senden fehlgeschlagen: " + e.getMessage());
        }
    }

    /**
     * Liefert die naechsten Nutzdaten in Reihenfolge an die Dateitransferschicht.
     * Im Zustand WAIT_FOR_START wird auf ein gueltiges Startpaket gewartet und
     * dessen Inhalt ab der Kennung "Start" geliefert.
     */
    @Override
    public byte[] data_ind_req(int... values) {
        try {
            if (rxState == RxState.WAIT_FOR_START) {
                return waitForStart();
            }
            return waitForData(values);
        } catch (IOException e) {
            System.err.println("Fehler beim Empfang: " + e.getMessage());
            rxState = RxState.WAIT_FOR_START;
            return null;
        }
    }

    private byte[] waitForStart() throws IOException {
        socket.setTimeout(0);
        while (true) {
            DatagramPacket p;
            if (pendingStart != null) {
                p = pendingStart;
                pendingStart = null;
            } else {
                p = socket.receivePacket();
            }
            if (p == null) {
                continue;
            }
            int sid = getSessionID(p);
            if (sid == finishedSession && finishedAck != null && !checkStart(p)) {
                // Nachlauf: letztes ACK ging verloren -> erneut senden
                Log.debug("Nachlauf: wiederhole letztes ACK fuer Session " + sid);
                socket.sendPacket(finishedAck, p.getSocketAddress());
                continue;
            }
            if (!checkStart(p)) {
                Log.debug("Paket ignoriert (kein gueltiges Startpaket)");
                continue;
            }
            sessionID = sid;
            peer = p.getSocketAddress();
            expectedNr = 1;
            rxState = RxState.WAIT_FOR_DATA;
            lastActivity = System.currentTimeMillis();
            Log.debug("Start empfangen, Session " + sid + " von " + peer);
            sendAck(0);
            return extractData(p, HEADER);
        }
    }

    private byte[] waitForData(int[] values) throws IOException {
        while (true) {
            long idle = System.currentTimeMillis() - lastActivity;
            int remaining = (int) (SESSION_TIMEOUT_MS - idle);
            if (remaining <= 0) {
                System.err.println("Timeout: keine Daten vom Client seit " + SESSION_TIMEOUT_MS / 1000
                        + " s, Abbruch der Sitzung");
                rxState = RxState.WAIT_FOR_START;
                return null;
            }
            socket.setTimeout(remaining);
            DatagramPacket p = socket.receivePacket();
            if (p == null) {
                continue;
            }
            int sid = getSessionID(p);
            if (sid != sessionID) {
                if (sid == finishedSession && finishedAck != null) {
                    socket.sendPacket(finishedAck, p.getSocketAddress());
                } else if (checkStart(p)
                        && System.currentTimeMillis() - lastActivity > TAKEOVER_IDLE_MS) {
                    System.err.println("Neue Sitzung " + sid + " ersetzt inaktive Sitzung " + sessionID);
                    pendingStart = p;
                    rxState = RxState.WAIT_FOR_START;
                    return null;
                } else {
                    Log.debug("Paket fremder Session " + sid + " ignoriert");
                }
                continue;
            }
            lastActivity = System.currentTimeMillis();
            int nr = getPacketNr(p);
            if (nr == expectedNr && p.getLength() > HEADER) {
                peer = p.getSocketAddress();
                sendAck(generateAckPacket(nr, values));
                expectedNr = (expectedNr + 1) & 0xFF;
                return extractData(p, HEADER);
            }
            // falsche Paketnummer (Duplikat, Luecke bei GBN, wiederholter Start):
            // letztes kumulatives ACK wiederholen
            Log.debug("Paket " + nr + " unerwartet (erwartet " + expectedNr + "), wiederhole ACK");
            if (lastAck != null) {
                socket.sendPacket(lastAck, p.getSocketAddress());
            }
        }
    }

    /** Empfaenger: Sitzung beenden, letztes ACK fuer den Nachlauf merken. */
    protected void finishReceiver() {
        if (rxState == RxState.WAIT_FOR_DATA) {
            finishedSession = sessionID;
            finishedAck = lastAck;
        }
        rxState = RxState.WAIT_FOR_START;
    }

    // ------------------------------------------------------------------
    // Getter
    // ------------------------------------------------------------------

    @Override
    public int getRetryCounterStat() {
        return retryCounterStat;
    }

    @Override
    public int getBackData() {
        return backData;
    }

    public boolean isBackDataValid() {
        return backDataValid;
    }

    @Override
    public int getRetransmissionCounter() {
        return retransmissionCounter;
    }

    @Override
    public int getMTU() {
        return MTU;
    }

    public int getSessionID() {
        return sessionID;
    }
}
