package com.makethefuture.voicesofthesector;

/**
 * Fits a piece of text on exactly one line by measuring real pixel width (not character count).
 * Pure Java: the caller supplies the measuring function (in the game it is LabelAPI.computeTextWidth).
 */
final class TextFit {

    static final String ELLIPSIS = "...";

    /** Measures how wide a piece of text is when drawn, in the same units as the width limit. */
    interface Measurer {
        float width(String text);
    }

    private TextFit() {
    }

    /** Collapses line breaks and repeated spaces so the text can never wrap on its own. */
    static String singleLine(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replaceAll("\\s+", " ").trim();
    }

    /**
     * Returns the text unchanged when it fits in maxWidth, otherwise the longest start of the text
     * followed by "..." that still fits. "..." is only ever added when something was cut off.
     */
    static String fit(String raw, float maxWidth, Measurer measurer) {
        String s = singleLine(raw);
        if (s.isEmpty() || measurer.width(s) <= maxWidth) {
            return s;
        }
        int lo = 0;
        int hi = s.length() - 1;
        int best = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            String candidate = s.substring(0, mid).trim() + ELLIPSIS;
            if (measurer.width(candidate) <= maxWidth) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        String result = s.substring(0, best).trim() + ELLIPSIS;
        return measurer.width(result) <= maxWidth ? result : "";
    }
}
