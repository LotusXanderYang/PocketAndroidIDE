package org.pocketide.esp32;

/** UI-thread selection guard: an edited source can never retain an earlier build. */
public final class FirmwareSelection {
    private long revision;
    private MergedFirmware selected;
    public long revision() { return revision; }
    public MergedFirmware get() { return selected; }
    public void clear() { selected = null; }
    public void edited() { revision++; clear(); }
    public void selectImported(MergedFirmware firmware) { selected = firmware; }
    public boolean selectBuilt(MergedFirmware firmware, long expectedRevision) {
        if (revision != expectedRevision) return false;
        selected = firmware;
        return true;
    }
}
