import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;

/**
 * Kapselt einen UDP-Socket. Alle gesendeten Pakete laufen ueber einen
 * {@link Channel}, der optional Verlust und Verzoegerung simuliert.
 * Simulationsparameter: -Dft.loss=0.1 -Dft.delay=10 -Dft.seed=1
 */
public class Socket {
    private static final int MAX_DATAGRAM = 2048;
    private final DatagramSocket socket;
    private final Channel channel;
    private SocketAddress remote;
    private int timeout;

    /** Client: Socket mit zufaelligem lokalen Port, Ziel host:port. */
    public Socket(String host, int port) throws SocketException {
        this.socket = new DatagramSocket();
        this.remote = new InetSocketAddress(host, port);
        if (((InetSocketAddress) remote).isUnresolved()) {
            throw new SocketException("Host nicht gefunden: " + host);
        }
        init();
        this.channel = new Channel(socket, lossFromProps(), delayFromProps());
    }

    /** Server: Socket auf festem Port mit Kanalsimulation. */
    public Socket(int port, double lossRate, int delayMs) throws SocketException {
        this.socket = new DatagramSocket(port);
        init();
        this.channel = new Channel(socket, lossRate, delayMs);
    }

    /** Server: Socket auf festem Port, Simulation aus den System-Properties. */
    public Socket(int port) throws SocketException {
        this(port, lossFromProps(), delayFromProps());
    }

    private void init() throws SocketException {
        try {
            socket.setReceiveBufferSize(1 << 20);
            socket.setSendBufferSize(1 << 20);
        } catch (SocketException ignored) {
            // Puffergroesse ist nur eine Optimierung
        }
    }

    static double lossFromProps() {
        return Double.parseDouble(System.getProperty("ft.loss", "0"));
    }

    static int delayFromProps() {
        return Integer.getInteger("ft.delay", 0);
    }

    /** Sendet an die aktuelle Gegenstelle. */
    public void sendPacket(byte[] data) throws IOException {
        sendPacket(data, remote);
    }

    /** Sendet an eine bestimmte Adresse. */
    public void sendPacket(byte[] data, SocketAddress to) throws IOException {
        channel.sendPacket(new DatagramPacket(data, data.length, to));
    }

    /**
     * Empfaengt ein Paket.
     *
     * @return das Paket oder null, falls der Timeout abgelaufen ist
     */
    public DatagramPacket receivePacket() throws IOException {
        DatagramPacket p = new DatagramPacket(new byte[MAX_DATAGRAM], MAX_DATAGRAM);
        try {
            return channel.receivePacket(p);
        } catch (SocketTimeoutException e) {
            return null;
        }
    }

    /** Timeout fuer receivePacket in ms (0 = unendlich). */
    public void setTimeout(int timeoutMs) throws SocketException {
        this.timeout = timeoutMs;
        socket.setSoTimeout(timeoutMs);
    }

    public int getTimeout() {
        return timeout;
    }

    public void setRemote(SocketAddress remote) {
        this.remote = remote;
    }

    public SocketAddress getRemote() {
        return remote;
    }

    public void close() {
        socket.close();
    }
}
