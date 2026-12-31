package in.ac.ap.acms.drafting;

/** Turns a Word file that this app has written into a PDF. Tests replace it. */
public interface PdfMaker {
    byte[] pdf(byte[] word);
}
