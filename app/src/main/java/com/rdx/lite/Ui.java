package com.rdx.lite;

import android.graphics.Typeface;

/**
 * Palette and type, in one place.
 * Direction: dusk, not candy. One warm plum-grey neutral ramp at very low
 * saturation, so surfaces never read as a colour on their own, and one dusty
 * rose accent used only for the connect state, the selection and the brand mark.
 * Contrast (WCAG): TEXT on BG 16:1, TEXT2 on SURFACE 7.6:1, TEXT3 on BG 4.6:1,
 * ON_ACCENT on ACCENT 8.3:1, ON_ACCENT_2 on ACCENT 4.6:1, ERR on SURFACE 7:1.
 */
final class Ui {
    static final int BG = 0xFF141114;          // page
    static final int SURFACE = 0xFF1D191D;     // rows, the connect disc
    static final int SURFACE2 = 0xFF262126;    // selected row
    static final int LINE = 0xFF2C262C;        // hairlines
    static final int LINE_STRONG = 0xFF3D353C; // idle radio ring, connecting track
    static final int TEXT = 0xFFF3EEF1;
    static final int TEXT2 = 0xFFB7ADB4;
    static final int TEXT3 = 0xFF8C8189;
    static final int ACCENT = 0xFFE49AB4;      // dusty rose
    static final int ACCENT_DIM = 0x55E49AB4;
    static final int ON_ACCENT = 0xFF2B1520;
    static final int ON_ACCENT_2 = 0xFF5C3447;
    static final int ERR = 0xFFF0A0A0;

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private Ui() { }
}
