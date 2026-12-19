import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Kanal mit optionaler Fehlersimulation (Paketverlust und Verzoegerung) fuer
 * die Senderichtung. Werden Client und Server mit Simulation gestartet, laesst
 * sich so jede Uebertragungsrichtung getrennt (auch asymmetrisch) stoeren.
 */
public class Channel {
    private final DatagramSocket socket;
    private double lossRate;
    private int delayMs;
    private final Random random;
    private ScheduledExecutorService scheduler;

    Channel(DatagramSocket socket, double lossRate, int delayMs) {
        this.socket = socket;
        long seed = Long.getLong("ft.seed", System.nanoTime());
        this.random = new Random(seed);
        setChannelSimulator(lossRate, delayMs);
    }

    public void setChannelSimulator(double lossRate, int delayMs) {
        this.lossRate = lossRate;
        this.delayMs = delayMs;
        if (delayMs > 0 && scheduler == null) {
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "channel-delay");
                t.setDaemon(true);
                return t;
            });
        }
    }

    public void sendPacket(DatagramPacket packet) throws IOException {
        if (simulateLoss()) {
            Log.debug("Channel: Paket verworfen (Simulation)");
            return;
        }
        if (delayMs <= 0) {
            socket.send(packet);
            return;
        }
        // Kopie anlegen, da der Aufrufer den Puffer weiterverwenden darf
        byte[] copy = java.util.Arrays.copyOfRange(packet.getData(), packet.getOffset(),
                packet.getOffset() + packet.getLength());
        DatagramPacket delayed = new DatagramPacket(copy, copy.length, packet.getSocketAddress());
        scheduler.schedule(() -> {
            try {
                socket.send(delayed);
            } catch (IOException e) {
                Log.debug("Channel: Senden fehlgeschlagen: " + e.getMessage());
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    public DatagramPacket receivePacket(DatagramPacket packet) throws IOException {
        socket.receive(packet);
        return packet;
    }

    private boolean simulateLoss() {
        return lossRate > 0 && random.nextDouble() < lossRate;
    }
}
