package io.github.internetbugs.localainotif;

import android.graphics.Matrix;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

/** Geometry shared by the stock keyguard count and the Reduce Interruptions label. */
final class LockIslandPlacement {
    final RectF bounds = new RectF();
    private final Matrix matrix = new Matrix();
    private View movedRow;
    private float nativeX;
    private float nativeY;
    private float appliedX;
    private float appliedY;

    void map(View source, ViewGroup host, float left, float top, float right, float bottom) {
        matrix.reset();
        source.transformMatrixToGlobal(matrix);
        host.transformMatrixToLocal(matrix);
        bounds.set(left, top, right, bottom);
        matrix.mapRect(bounds);
        bounds.offset(host.getScrollX(), host.getScrollY());
    }

    private static boolean isIsland(View view) {
        return TextUtils.equals("锁屏超级岛", view.getContentDescription())
                && view.isShown() && view.getAlpha() > 0f && view.getTransitionAlpha() > 0f
                && view.getWidth() > 1 && view.getHeight() > 1;
    }

    static boolean hasIsland(View host) {
        if (!(host.getRootView() instanceof ViewGroup root)) return false;
        for (int i = 0; i < root.getChildCount(); i++) {
            if (isIsland(root.getChildAt(i))) return true;
        }
        return false;
    }

    float safeTop(ViewGroup host, float left, float right, float y, float height) {
        if (!(host.getRootView() instanceof ViewGroup root)) return y;
        // Primary and secondary islands are direct window children. Recheck earlier siblings
        // if moving above one island puts the row into another.
        float previous;
        do {
            previous = y;
            for (int i = 0; i < root.getChildCount(); i++) {
                View island = root.getChildAt(i);
                if (!isIsland(island)) continue;
                // HyperMusicCover moves this root child with setAnimationMatrix in AOD.
                // transformMatrixToGlobal includes its ordinary transform only. Compose the
                // two in the same order as Android's renderer: slot * animation * view.
                matrix.reset();
                root.transformMatrixToGlobal(matrix);
                matrix.preTranslate(island.getLeft() - root.getScrollX(),
                        island.getTop() - root.getScrollY());
                Matrix animation = island.getAnimationMatrix();
                if (animation != null) matrix.preConcat(animation);
                matrix.preConcat(island.getMatrix());
                host.transformMatrixToLocal(matrix);
                bounds.set(0f, 0f, island.getWidth(), island.getHeight());
                matrix.mapRect(bounds);
                bounds.offset(host.getScrollX(), host.getScrollY());
                if (left < bounds.right && right > bounds.left && !bounds.isEmpty()
                        && y < bounds.bottom && y + height > bounds.top) {
                    y = bounds.top - 4f * host.getResources().getDisplayMetrics().density - height;
                }
            }
        } while (y < previous);
        return y;
    }

    /** Both callers lay out the row in its immediate parent's coordinate space. */
    void mapNativeRow(View row, ViewGroup parent) {
        map(row, parent, 0f, 0f, row.getWidth(), row.getHeight());
        // Ignore our previous offset when testing for collisions on the next frame.
        if (row == movedRow) {
            if (row.getTranslationX() == appliedX) bounds.offset(nativeX - appliedX, 0f);
            if (row.getTranslationY() == appliedY) bounds.offset(0f, nativeY - appliedY);
        }
    }

    void offsetRow(View row, float dx, float dy) {
        if (dx == 0f && dy == 0f) {
            clearRowOffset();
            return;
        }
        if (row != movedRow) clearRowOffset();
        // SystemUI may start a new animation on either axis between two frames.
        if (row != movedRow || row.getTranslationX() != appliedX) nativeX = row.getTranslationX();
        if (row != movedRow || row.getTranslationY() != appliedY) nativeY = row.getTranslationY();
        movedRow = row;
        appliedX = nativeX + dx;
        appliedY = nativeY + dy;
        if (row.getTranslationX() != appliedX) row.setTranslationX(appliedX);
        if (row.getTranslationY() != appliedY) row.setTranslationY(appliedY);
    }

    void clearRowOffset() {
        if (movedRow == null) return;
        if (movedRow.getTranslationX() == appliedX && appliedX != nativeX) {
            movedRow.setTranslationX(nativeX);
        }
        if (movedRow.getTranslationY() == appliedY && appliedY != nativeY) {
            movedRow.setTranslationY(nativeY);
        }
        movedRow = null;
    }
}
