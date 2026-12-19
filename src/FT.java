/** Schnittstelle fuer die Dateitransfer-Schicht. */
public interface FT {
    /** Server: wartet auf eine Uebertragung und empfaengt eine Datei. */
    boolean file_init();

    /** Client: sendet eine Datei an den Server. */
    boolean file_req();
}
