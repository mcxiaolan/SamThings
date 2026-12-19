package com.lantianya.aodcoverwallpaper.settings;

public final class CoverRotation {

    public static final int DISPLAY_ID = 1;
    public static final int AUTO = -1;

    private CoverRotation() {
    }

    public static int normalize(int mode) {
        return mode >= AUTO && mode <= 3 ? mode : AUTO;
    }

    public static String command(int mode) {
        if (mode != normalize(mode)) {
            throw new IllegalArgumentException("Invalid cover rotation");
        }
        String display = " -d " + DISPLAY_ID;
        if (mode == AUTO) {
            return "wm fixed-to-user-rotation" + display + " default"
                    + " && wm user-rotation" + display + " free";
        }
        return "wm fixed-to-user-rotation" + display + " enabled"
                + " && wm user-rotation" + display + " lock " + mode;
    }

}
