import java.io.IOException;
import java.net.DatagramPacket;

/**
 * Go-Back-N (Sender). Es duerfen bis zu min(lokales Fenster, Server-Limit)
 * Pakete unbestaetigt unterwegs sein. ACKs sind kumulativ. Bei Timeout des
 * aeltesten Pakets werden alle unbestaetigten Pakete erneut gesendet.
 * Kein eigener Thread noetig: ACKs werden vom Betriebssystem gepuffert und
 * abgeholt, sobald das Fenster voll ist.
 */
public class GBN extends ARQAbst {

    private final int localWindow;
    private int window;                       // effektives Fenster
    private final byte[][] buffer = new byte[256][];
    private final long[] sendTime = new long[256];
    private final boolean[] retransmitted = new boolean[256];
    private int base;                         // aeltestes unbestaetigtes Paket
    private int outstanding;                  // Anzahl unbestaetigter Pakete
    private int retries;                      // Wiederholungen fuer base
    private final TimeoutCalculation timeout = new TimeoutCalculation();

    public GBN(Socket socket, int windowSize) {
        super(socket);
        this.localWindow = Math.max(1, Math.min(255, windowSize));
        this.window = 1; // bis zum ersten ACK (Startpaket) nur 1 Paket
    }

    @Override
    public boolean data_req(byte[] hlData, int hlSize, boolean lastTransmission) {
        try {
            while (outstanding >= window) {
                if (!processAck()) {
                    return false;
                }
            }
            byte[] packet = generateDataPacket(hlData, hlSize);
            int nr = seqNr;
            buffer[nr] = packet;
            sendTime[nr] = System.nanoTime();
            retransmitted[nr] = false;
            socket.sendPacket(packet);
            if (outstanding == 0) {
                base = nr;
                retries = 0;
                timeout.setStartTime();
            }
            outstanding++;
            seqNr = (seqNr + 1) & 0xFF;
            if (lastTransmission) {
                while (outstanding > 0) {
                    if (!processAck()) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IOException e) {
            System.err.println("Fehler beim Senden: " + e.getMessage());
            return false;
        }
    }

    /**
     * Wartet auf ein ACK oder den Timeout und verarbeitet es.
     *
     * @return false nach zu vielen Wiederholungen
     */
    private boolean processAck() throws IOException {
        socket.setTimeout(timeout.remaining());
        DatagramPacket ack = socket.receivePacket();
        if (ack == null) {
            return handleTimeout();
        }
        if (ack.getLength() < ACK_LEN || getSessionID(ack) != sessionID) {
            Log.debug("ACK fremder Session ignoriert");
            return true;
        }
        int nr = getPacketNr(ack);
        int diff = (nr - base) & 0xFF;
        if (diff >= outstanding) {
            Log.debug("altes/doppeltes ACK " + nr + " ignoriert (base " + base + ")");
            return true;
        }
        // kumulatives ACK: base .. nr bestaetigt
        if (!retransmitted[nr]) {
            timeout.updateRto(System.nanoTime() - sendTime[nr]);
        } else {
            timeout.resetBackoff();
        }
        for (int i = 0; i <= diff; i++) {
            buffer[(base + i) & 0xFF] = null;
        }
        base = (nr + 1) & 0xFF;
        outstanding -= diff + 1;
        retries = 0;
        int limit = getAckWindow(ack);
        window = Math.max(1, Math.min(localWindow, limit));
        getAckData(ack);
        if (outstanding > 0) {
            timeout.setStartTime();
        }
        return true;
    }

    private boolean handleTimeout() throws IOException {
        if (++retries > MAX_RETRIES) {
            System.err.println("\nAbbruch: Paket " + base + " nach " + MAX_RETRIES
                    + " Wiederholungen nicht bestaetigt.");
            return false;
        }
        retryCounterStat = Math.max(retryCounterStat, retries);
        timeout.backoff();
        Log.debug("Timeout base " + base + ", sende " + outstanding + " Pakete erneut, RTO " + timeout.getRto());
        for (int i = 0; i < outstanding; i++) {
            int n = (base + i) & 0xFF;
            retransmitted[n] = true;
            socket.sendPacket(buffer[n]);
            retransmissionCounter++;
        }
        timeout.setStartTime();
        return true;
    }

    public int getWindow() {
        return window;
    }

    public int getRto() {
        return timeout.getRto();
    }

    @Override
    public void closeConnection() {
        finishReceiver();
    }
}
