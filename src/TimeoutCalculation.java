/**
 * Dynamische Berechnung des Retransmission-Timeouts nach dem Verfahren von
 * TCP (RFC 6298, Jacobson/Karels) mit Karn-Algorithmus und exponentiellem
 * Backoff. Mit -Dft.fixedRto=ms wird ein starrer Timeout verwendet.
 */
public class TimeoutCalculation {
    static final int INITIAL_RTO = 1000;   // Startwert laut Protokoll: 1 s
    static final int MIN_RTO = 20;         // ms
    static final int MAX_RTO = 3000;       // ms
    static final int CLOCK_GRANULARITY = 10; // ms (G in RFC 6298)
    private static final double ALPHA = 1.0 / 8;
    private static final double BETA = 1.0 / 4;

    private long startTime;     // ns
    private int rto;            // ms (aktuell, ggf. mit Backoff)
    private int computedRto;    // ms (aus SRTT/RTTVAR berechnet, ohne Backoff)
    private double srtt = -1;   // ms
    private double rttvar;      // ms
    private final int fixedRto;

    public TimeoutCalculation() {
        fixedRto = Integer.getInteger("ft.fixedRto", 0);
        rto = fixedRto > 0 ? fixedRto : INITIAL_RTO;
        computedRto = rto;
    }

    /** Startet die Zeitmessung (beim Senden eines Pakets). */
    public void setStartTime() {
        startTime = System.nanoTime();
    }

    public long getStartTime() {
        return startTime;
    }

    public int getRto() {
        return rto;
    }

    /** Verbleibende Zeit bis zum Timeout in ms (mindestens 1). */
    public int remaining() {
        long elapsed = (System.nanoTime() - startTime) / 1_000_000;
        return (int) Math.max(1, rto - elapsed);
    }

    /** true, wenn der Timeout abgelaufen ist. */
    public boolean checkRto(long nowNanos) {
        return (nowNanos - startTime) / 1_000_000 >= rto;
    }

    /** RTT-Messung seit setStartTime() einarbeiten. */
    public void updateRto() {
        calculateRto(System.nanoTime() - startTime);
    }

    /** Messwert (in ns) einarbeiten, z.B. bei GBN mit eigener Sendezeit je Paket. */
    public void updateRto(long sampleNanos) {
        calculateRto(sampleNanos);
    }

    /** Timeout manuell setzen. */
    public void updateRto(int newRto) {
        rto = newRto;
    }

    /**
     * Backoff aufheben, sobald wieder ein neues ACK eintrifft (der Kanal also
     * wieder funktioniert). Ohne diesen Schritt bliebe der verdoppelte Timeout
     * bei hoher Verlustrate dauerhaft stehen, weil wegen Karn kaum gueltige
     * Messwerte entstehen.
     */
    public void resetBackoff() {
        rto = computedRto;
    }

    /** Exponentieller Backoff nach einem Timeout. */
    public void backoff() {
        if (fixedRto > 0) {
            return;
        }
        rto = Math.min(rto * 2, MAX_RTO);
    }

    private void calculateRto(long sampleNanos) {
        if (fixedRto > 0) {
            return;
        }
        double r = sampleNanos / 1e6;
        if (srtt < 0) {
            srtt = r;
            rttvar = r / 2;
        } else {
            rttvar = (1 - BETA) * rttvar + BETA * Math.abs(srtt - r);
            srtt = (1 - ALPHA) * srtt + ALPHA * r;
        }
        int value = (int) Math.ceil(srtt + Math.max(CLOCK_GRANULARITY, 4 * rttvar));
        computedRto = Math.min(MAX_RTO, Math.max(MIN_RTO, value));
        rto = computedRto;
    }

    public double getSrtt() {
        return srtt;
    }
}
