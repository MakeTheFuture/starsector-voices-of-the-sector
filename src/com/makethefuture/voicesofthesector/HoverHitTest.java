package com.makethefuture.voicesofthesector;

import java.util.List;

/**
 * Works out which dialog choice the mouse is on by comparing the cursor with each button's rectangle.
 *
 * The game reports button rectangles in interface units, while the mouse is reported in screen pixels, so the
 * mouse position is divided by the interface scale first (100% = 1.0, 125% = 1.25, 150% = 1.5). Pure Java so it
 * is fully unit-testable.
 */
final class HoverHitTest {

    /** One button's on-screen rectangle (bottom-left corner plus size), in interface units. */
    static final class Rect {
        final float x;
        final float y;
        final float width;
        final float height;

        Rect(float x, float y, float width, float height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    private HoverHitTest() {
    }

    /** Converts a raw mouse coordinate (screen pixels) into interface units. A missing or silly scale counts as 1.0. */
    static float toInterfaceUnits(float rawPixels, float scaleMult) {
        float scale = (Float.isNaN(scaleMult) || scaleMult <= 0.01f) ? 1f : scaleMult;
        return rawPixels / scale;
    }

    /** True when the point is on the rectangle (its edges count as inside). */
    static boolean contains(Rect r, float mx, float my) {
        return r != null
                && r.x <= mx && mx <= r.x + r.width
                && r.y <= my && my <= r.y + r.height;
    }

    /**
     * The index of the first rectangle under the mouse, or -1.
     *
     * @param rawMouseX raw mouse X in screen pixels (LWJGL Mouse.getX())
     * @param rawMouseY raw mouse Y in screen pixels, counted from the bottom of the screen (LWJGL Mouse.getY())
     * @param scaleMult the interface scale (Global.getSettings().getScreenScaleMult())
     */
    static int firstHit(List<Rect> rects, int rawMouseX, int rawMouseY, float scaleMult) {
        if (rects == null || rects.isEmpty()) {
            return -1;
        }
        float mx = toInterfaceUnits(rawMouseX, scaleMult);
        float my = toInterfaceUnits(rawMouseY, scaleMult);
        for (int i = 0; i < rects.size(); i++) {
            if (contains(rects.get(i), mx, my)) {
                return i;
            }
        }
        return -1;
    }
}
