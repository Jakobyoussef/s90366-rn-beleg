/**
 * Schnittstelle fuer eine ARQ-Schicht (Automatic Repeat reQuest).
 * Sender:    data_req()      uebergibt Daten der hoeheren Schicht und sichert die Uebertragung.
 * Empfaenger: data_ind_req() liefert die naechsten Daten in richtiger Reihenfolge an die hoehere Schicht.
 */
public interface ARQ {

    /**
     * Sendet Daten der hoeheren Schicht gesichert.
     *
     * @param hlData           Nutzdaten der hoeheren Schicht
     * @param hlSize           Anzahl gueltiger Bytes in hlData
     * @param lastTransmission true: es wird gewartet, bis alle bisher gesendeten
     *                         Pakete bestaetigt sind (Startpaket, CRC-Paket)
     * @return true bei Erfolg, false nach Abbruch (zu viele Wiederholungen)
     */
    boolean data_req(byte[] hlData, int hlSize, boolean lastTransmission);

    /**
     * Liefert die naechsten Daten in richtiger Reihenfolge.
     *
     * @param values optionale Zusatzdaten, die als 32-Bit-Werte an die Bestaetigung
     *               angehaengt werden (CRC im letzten ACK)
     * @return Nutzdaten oder null bei Timeout / Sitzungsabbruch
     */
    byte[] data_ind_req(int... values);

    /** Beendet die Verbindung (Empfaenger: Nachlaufphase fuer verlorene ACKs). */
    void closeConnection();

    int getRetryCounterStat();

    int getBackData();

    int getRetransmissionCounter();

    int getMTU();
}
