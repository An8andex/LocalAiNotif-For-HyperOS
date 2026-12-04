package io.github.internetbugs.localainotif;

/** Regression cases for the local coordinates and stroke used by SystemUI's card rim. */
final class CardGlowGeometryTest {
    public static void main(String[] args) {
        clippedRtlCard();
        fullStrokeFitsAtBottom();
        independentRoundedCorners();
        noRimForRearStack();
        tinyOrHiddenCard();
        System.out.println("CardGlowGeometryTest passed");
    }

    private static void clippedRtlCard() {
        var face = CardGlowGeometry.nativeBounds(340, 300, 132, true, 14, 21);
        equal(new CardGlowGeometry.Bounds(40, 14, 340, 111), face, "native RTL viewport");
        equal(new CardGlowGeometry.Bounds(40, 18, 334, 96),
                face.intersect(new CardGlowGeometry.Bounds(0, 18, 334, 96)), "parent clip");
    }

    private static void fullStrokeFitsAtBottom() {
        var face = new CardGlowGeometry.Bounds(0, 8, 300, 96);
        var stroke = CardGlowGeometry.inside(face, 22, 22, 8);
        equal(new CardGlowGeometry.Bounds(4.5f, 12.5f, 295.5f, 91.5f),
                stroke.bounds(), "full eight pixel stroke plus its anti-alias fringe");
    }

    private static void independentRoundedCorners() {
        var face = new CardGlowGeometry.Bounds(0, 0, 300, 200);
        var stroke = CardGlowGeometry.inside(face, 30, 13, 5);
        equal(27f, stroke.topRadius(), "top corner");
        equal(10f, stroke.bottomRadius(), "bottom corner");
        equal(0f, CardGlowGeometry.inside(face, 30, 0, 5).bottomRadius(), "square bottom");
        var shortCard = CardGlowGeometry.inside(new CardGlowGeometry.Bounds(0, 0, 300, 40), 50, 50, 5);
        equal(17f, shortCard.topRadius(), "radius limited by stroke rectangle");
    }

    private static void noRimForRearStack() {
        equal(true, CardGlowGeometry.isRearStacked(1.6f, false), "rear card");
        equal(false, CardGlowGeometry.isRearStacked(0.4f, true), "front stacked card");
        equal(false, CardGlowGeometry.isRearStacked(0.01f, false), "settled card");
    }

    private static void tinyOrHiddenCard() {
        var hidden = CardGlowGeometry.nativeBounds(340, 300, 100, false, 30, 70);
        equal(null, CardGlowGeometry.inside(hidden, 22, 22, 5), "fully cropped card");
        equal(null, CardGlowGeometry.inside(new CardGlowGeometry.Bounds(0, 0, 300, 4),
                22, 22, 5), "card smaller than the stroke");
    }

    private static void equal(Object expected, Object actual, String what) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }
}
