package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Local digest history page: shows the last three days and opens one digest detail. */
public final class DigestHistoryActivity extends Activity {
    private static final long HISTORY_KEEP_MS = 3L * 24L * 60L * 60L * 1000L;

    private HyperSettingsUi.Palette mPalette;
    private LinearLayout mListContainer;
    private HyperSettingsUi.NavRowParts mClearRow;
    private long mTargetAt;
    private boolean mTargetOpened;
    private boolean mClearing;

    private static final class Entry {
        final long at;
        final String title;
        final String body;
        final int count;
        final String fx;
        final String glow;

        Entry(long at, String title, String body, int count, String fx, String glow) {
            this.at = at;
            this.title = title;
            this.body = body;
            this.count = count;
            this.fx = fx;
            this.glow = glow;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean dark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);
        mPalette = HyperSettingsUi.Palette.of(dark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        mTargetAt = getIntent() != null
                ? getIntent().getLongExtra(NotificationEffect.EXTRA_DIGEST_AT, 0L) : 0L;
        setContentView(buildView());
        loadHistory();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        mTargetAt = intent != null
                ? intent.getLongExtra(NotificationEffect.EXTRA_DIGEST_AT, 0L) : 0L;
        mTargetOpened = false;
        loadHistory();
    }

    private View buildView() {
        String pageTitle = Messages.DIGEST_HISTORY_TITLE.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, true);
        LinearLayout content = shell.content;

        LinearLayout clearCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mClearRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.DIGEST_HISTORY_CLEAR.get(), Messages.DIGEST_HISTORY_CLEAR_HINT.get(),
                "", false, true, true);
        mClearRow.row.setOnClickListener(v -> confirmClear());
        clearCard.addView(mClearRow.row);
        content.addView(clearCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.DIGEST_HISTORY_RECENT.get(), 16));
        mListContainer = new LinearLayout(this);
        mListContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(mListContainer);

        content.addView(HyperSettingsUi.createFooter(this, mPalette, Messages.DIGEST_HISTORY_FOOTER.get()));
        return shell.root;
    }

    private void loadHistory() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle reply = null;
            try {
                reply = getContentResolver().call(Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_GET_DIGEST_HISTORY, null, null);
            } catch (RuntimeException ignored) {
            }
            String raw = reply != null && "0".equals(reply.getString("status"))
                    ? reply.getString("history", "[]") : "[]";
            List<Entry> entries = parseEntries(raw, System.currentTimeMillis());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                render(entries);
            });
        });
    }

    private static List<Entry> parseEntries(String raw, long now) {
        ArrayList<Entry> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray array = new JSONArray(raw);
            long cutoff = now - HISTORY_KEEP_MS;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                long at = item.optLong("at", 0L);
                if (at < cutoff || at <= 0L) continue;
                out.add(new Entry(at,
                        item.optString("title", ""),
                        item.optString("body", ""),
                        item.optInt("count", 0),
                        item.optString("fx", ""),
                        item.optString("glow", "")));
            }
        } catch (Throwable ignored) {
        }
        out.sort(Comparator.comparingLong((Entry e) -> e.at).reversed());
        return out;
    }

    private void render(List<Entry> entries) {
        mListContainer.removeAllViews();
        mClearRow.value.setText(entries.isEmpty()
                ? Messages.DIGEST_HISTORY_EMPTY.get()
                : Messages.DIGEST_HISTORY_COUNT.format(entries.size()));
        mClearRow.row.setClickable(!entries.isEmpty());
        mClearRow.row.setAlpha(entries.isEmpty() ? 0.5f : 1f);
        if (entries.isEmpty()) {
            TextView empty = HyperSettingsUi.createText(this, Messages.DIGEST_HISTORY_EMPTY.get(),
                    14f, 400, mPalette.textSecondary);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, HyperSettingsUi.dp(this, 24), 0, HyperSettingsUi.dp(this, 24));
            mListContainer.addView(empty, HyperSettingsUi.fullWidthParams(0));
            return;
        }
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            boolean first = i == 0;
            boolean last = i == entries.size() - 1;
            if (!first) card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
            String preview = entry.body.replace('\n', ' ').replace('\r', ' ').trim();
            if (preview.length() > 90) preview = preview.substring(0, 90) + "…";
            HyperSettingsUi.NavRowParts row = HyperSettingsUi.createNavRow(this, mPalette,
                    entry.title.isBlank() ? Messages.DIGEST_NOTIFICATION_TITLE.get() : entry.title,
                    preview,
                    formatTime(entry.at),
                    false, first, last);
            row.row.setOnClickListener(v -> showDetail(entry));
            card.addView(row.row);
        }
        mListContainer.addView(card);
        if (!mTargetOpened && mTargetAt > 0L) {
            for (Entry entry : entries) {
                if (entry.at == mTargetAt) {
                    mTargetOpened = true;
                    showDetail(entry);
                    break;
                }
            }
        }
    }

    private void showDetail(Entry entry) {
        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        TextView badge = HyperSettingsUi.createInlineBadge(this, mPalette,
                formatTime(entry.at) + " · " + Messages.DIGEST_HISTORY_COUNT.format(entry.count), true);
        LinearLayout sheet = HyperSettingsUi.createDetailSheet(this, mPalette,
                entry.title.isBlank() ? Messages.DIGEST_NOTIFICATION_TITLE.get() : entry.title, badge);
        TextView body = HyperSettingsUi.createText(this, entry.body, 14.5f, 400, mPalette.textPrimary);
        body.setLineSpacing(HyperSettingsUi.dp(this, 3), 1f);
        sheet.addView(body, HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 12)));
        TextView close = HyperSettingsUi.createSheetButton(this, mPalette,
                Messages.CLOSE.get(), HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 16));
        sheet.addView(close, closeLp);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(sheet);
        HyperSettingsUi.attachBottomSheetContent(this, dialog, scroll);
        dialog.show();
    }

    private void confirmClear() {
        if (mClearing || mClearRow == null || !mClearRow.row.isClickable()) return;
        HyperSettingsUi.showConfirmDialog(this, mPalette,
                Messages.DIGEST_HISTORY_CLEAR_TITLE.get(), Messages.DIGEST_HISTORY_CLEAR_CONFIRM.get(),
                Messages.DIGEST_HISTORY_CLEAR_ACTION.get(), true, this::clearHistory);
    }

    private void clearHistory() {
        if (mClearing) return;
        mClearing = true;
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle reply = null;
            try {
                reply = getContentResolver().call(Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_CLEAR_DIGEST_HISTORY, null, null);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = reply;
            runOnUiThread(() -> {
                mClearing = false;
                if (isFinishing() || isDestroyed()) return;
                if (result != null && "0".equals(result.getString("status"))) {
                    Toast.makeText(this, Messages.DIGEST_HISTORY_CLEARED.get(), Toast.LENGTH_SHORT).show();
                    mTargetAt = 0L;
                    loadHistory();
                } else {
                    Toast.makeText(this, Messages.DIGEST_SAVE_FAILED.get(), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private static String formatTime(long at) {
        return DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
                .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
    }
}
