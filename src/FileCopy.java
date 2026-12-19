import java.net.SocketException;

/**
 * Programmeinstieg.
 * Client: FileCopy client host port datei [fenstergroesse 1-100]
 * Server: FileCopy server port
 *
 * Optionen (System-Properties): -Dft.loss=0.1 -Dft.delay=10 -Dft.seed=1
 * -Dft.fixedRto=1000 -Dft.maxRetries=10 -Dft.serverWindow=100 -Dft.debug=true
 */
public class FileCopy {

    public FileCopy() {
    }

    public static void main(String[] args) {
        if (args.length >= 1 && args[0].equals("server") && args.length == 2) {
            handleConnection(parsePort(args[1]));
        } else if (args.length >= 1 && args[0].equals("client") && (args.length == 4 || args.length == 5)) {
            int window = 1;
            if (args.length == 5) {
                try {
                    window = Integer.parseInt(args[4]);
                } catch (NumberFormatException e) {
                    window = -1;
                }
                if (window < 1 || window > 100) {
                    System.err.println("Fenstergroesse muss zwischen 1 und 100 liegen.");
                    System.exit(2);
                }
            }
            sendFile(args[1], parsePort(args[2]), args[3], (byte) window);
        } else {
            System.err.println("Aufruf:");
            System.err.println("  filetransfer client <host> <port> <datei> [fenstergroesse 1-100]");
            System.err.println("  filetransfer server <port>");
            System.exit(2);
        }
    }

    private static int parsePort(String s) {
        try {
            int p = Integer.parseInt(s);
            if (p > 0 && p < 65536) {
                return p;
            }
        } catch (NumberFormatException ignored) {
            // unten behandelt
        }
        System.err.println("Ungueltiger Port: " + s);
        System.exit(2);
        return -1;
    }

    private static void handleConnection(int port) {
        Socket socket;
        try {
            socket = new Socket(port);
        } catch (SocketException e) {
            System.err.println("Port " + port + " kann nicht geoeffnet werden: " + e.getMessage());
            System.exit(1);
            return;
        }
        FileTransfer.printServerVersion();
        System.out.println("Server laeuft auf Port " + port);
        FileTransfer ft = new FileTransfer(socket, ".");
        while (true) {
            ft.file_init();
            System.out.println();
        }
    }

    private static void sendFile(String host, int port, String fileName, byte window) {
        Socket socket;
        try {
            socket = new Socket(host, port);
        } catch (SocketException e) {
            System.err.println("Socket-Fehler: " + e.getMessage());
            System.exit(1);
            return;
        }
        FileTransfer ft = new FileTransfer(host, socket, fileName, window);
        boolean ok = ft.file_req();
        socket.close();
        System.exit(ok ? 0 : 1);
    }
}
