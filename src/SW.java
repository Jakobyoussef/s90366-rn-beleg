import java.io.IOException;
import java.net.DatagramPacket;

/**
 * Stop-and-Wait-Protokoll (Sender). Nach jedem Paket wird auf die passende
 * Bestaetigung gewartet; bei Timeout wird das Paket bis zu 10 mal wiederholt.
 * Der Empfaenger ist in {@link ARQAbst} implementiert.
 */
public class SW extends ARQAbst {

    private enum State { WAIT_FOR_HL_DATA, WAIT_FOR_ACK }

    private State state = State.WAIT_FOR_HL_DATA;
    private final TimeoutCalculation timeout = new TimeoutCalculation();
    private int serverLimit = 1;
    private byte[] currentPacket;

    public SW(Socket socket) {
        super(socket);
    }

    public SW(Socket socket, int mtu) {
        super(socket, mtu);
    }

    @Override
    public boolean data_req(byte[] hlData, int hlSize, boolean lastTransmission) {
        currentPacket = generateDataPacket(hlData, hlSize);
        try {
            socket.sendPacket(currentPacket);
        } catch (IOException e) {
            System.err.println("Fehler beim Senden: " + e.getMessage());
            return false;
        }
        timeout.setStartTime();
        state = State.WAIT_FOR_ACK;
        boolean ok = waitForAck(seqNr);
        state = State.WAIT_FOR_HL_DATA;
        if (ok) {
            seqNr = (seqNr + 1) & 0xFF;
        }
        return ok;
    }

    /**
     * Wartet auf das ACK fuer Paket nr. Falsche ACKs werden ignoriert, bei
     * Timeout wird das Paket wiederholt.
     */
    protected boolean waitForAck(int nr) {
        try {
            return waitForAckLoop(nr);
        } catch (IOException e) {
            System.err.println("Fehler beim Empfang: " + e.getMessage());
            return false;
        }
    }

    private boolean waitForAckLoop(int nr) throws IOException {
        int retries = 0;
        boolean retransmitted = false;
        long firstSend = timeout.getStartTime();
        while (true) {
            socket.setTimeout(timeout.remaining());
            DatagramPacket ack = socket.receivePacket();
            if (ack == null) {
                // Timeout
                if (++retries > MAX_RETRIES) {
                    System.err.println("\nAbbruch: Paket " + nr + " nach " + MAX_RETRIES
                            + " Wiederholungen nicht bestaetigt.");
                    return false;
                }
                retryCounterStat = Math.max(retryCounterStat, retries);
                retransmissionCounter++;
                timeout.backoff();
                Log.debug("Timeout Paket " + nr + ", Wiederholung " + retries + ", RTO " + timeout.getRto());
                socket.sendPacket(currentPacket);
                timeout.setStartTime();
                retransmitted = true;
                continue;
            }
            if (ack.getLength() < ACK_LEN || getSessionID(ack) != sessionID || getPacketNr(ack) != nr) {
                Log.debug("falsches ACK ignoriert");
                continue;
            }
            // korrektes ACK
            if (!retransmitted) { // Karn: nur nicht wiederholte Pakete messen
                timeout.updateRto(System.nanoTime() - firstSend);
            } else {
                timeout.resetBackoff();
            }
            serverLimit = getAckWindow(ack);
            getAckData(ack);
            return true;
        }
    }

    /** vom Server vorgegebenes Fenster (bei SW nur informativ). */
    public int getServerLimit() {
        return serverLimit;
    }

    public int getRto() {
        return timeout.getRto();
    }

    @Override
    public void closeConnection() {
        finishReceiver();
    }
}
