package io.github.internetbugs.localainotif;

/** Calculates the center line of a stroke contained by the visible card. All values are pixels. */
final class CardGlowGeometry {
    record Bounds(float left, float top, float right, float bottom) {
        Bounds intersect(Bounds other) {
            return new Bounds(Math.max(left, other.left), Math.max(top, other.top),
                    Math.min(right, other.right), Math.min(bottom, other.bottom));
        }

        boolean hasArea() {
            return Float.isFinite(left) && Float.isFinite(top) && Float.isFinite(right)
                    && Float.isFinite(bottom) && right > left && bottom > top;
        }
    }

    record Stroke(Bounds bounds, float topRadius, float bottomRadius) {}

    private CardGlowGeometry() {}

    static Bounds nativeBounds(int layoutWidth, int actualWidth, int actualHeight, boolean rtl,
            int topCut, int bottomCut) {
        int left = rtl ? layoutWidth - actualWidth : 0;
        return new Bounds(left, Math.max(0, topCut), left + actualWidth,
                actualHeight - Math.max(0, bottomCut));
    }

    static boolean isRearStacked(float progress, boolean firstStackedCard) {
        // HyperOS uses a separate scale/offset curve for its front card. A small tolerance
        // prevents flicker when the native animation settles back to zero.
        return progress > 0.015f && !firstStackedCard;
    }

    static Stroke inside(Bounds face, float topRadius, float bottomRadius, float widestStroke) {
        if (!face.hasArea() || !(widestStroke > 0f) || !Float.isFinite(widestStroke)) return null;
        // Center a full stroke inside the clip, including the anti-aliasing fringe.
        float inset = widestStroke / 2f + 0.5f;
        Bounds line = new Bounds(face.left + inset, face.top + inset,
                face.right - inset, face.bottom - inset);
        if (!line.hasArea()) return null;
        float maxRadius = Math.min(line.right - line.left, line.bottom - line.top) / 2f;
        return new Stroke(line, insetRadius(topRadius, inset, maxRadius),
                insetRadius(bottomRadius, inset, maxRadius));
    }

    private static float insetRadius(float radius, float inset, float maxRadius) {
        return Float.isFinite(radius) ? Math.min(maxRadius, Math.max(0f, radius - inset)) : 0f;
    }
}
