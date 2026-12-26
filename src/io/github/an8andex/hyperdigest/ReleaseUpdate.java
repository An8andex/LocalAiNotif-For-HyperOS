package io.github.an8andex.hyperdigest;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

final class ReleaseUpdate {
    private static final String TAG = "LocalAiNotif";
    private static final String REPOSITORY = "An8andex/LocalAiNotif-For-HyperOS";
    static final String REPO_URL = "https://github.com/" + REPOSITORY;
    private static final String LATEST_URL = "https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=30";
    private static final String ATOM_URL = REPO_URL + "/releases.atom";
    private static final Pattern ATOM_ENTRY = Pattern.compile("<entry>(.*?)</entry>", Pattern.DOTALL);
    private static final Pattern ATOM_LINK = Pattern.compile("href=\"([^\"]*?/releases/tag/([^\"#?]+))\"");
    private static final Pattern ATOM_TITLE = Pattern.compile("<title>(.*?)</title>", Pattern.DOTALL);
    private static final Pattern ATOM_CONTENT = Pattern.compile("<content[^>]*>(.*?)</content>", Pattern.DOTALL);
    /** Accepts this repository's "58-2.8.3" tags as well as upstream "v2.3.5" tags. */
    private static final Pattern VERSION = Pattern.compile(
            "(?:v|\\d+-)?(\\d+)\\.(\\d+)\\.(\\d+)((?:-[0-9A-Za-z.-]+|[A-Za-z][0-9A-Za-z.-]*)?)");
    private static final Pattern INSTALLED_VERSION =
            Pattern.compile("v?(\\d+)\\.(\\d+)\\.(\\d+)((?:-[0-9A-Za-z.-]+|[A-Za-z][0-9A-Za-z.-]*)?)");
    private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern INSTALL_SECTION_HEADING =
            Pattern.compile("^#{1,3}[ \\t]+选择安装包[ \\t]*$");
    private static final Pattern ANY_HEADING = Pattern.compile("^(#{1,6})[ \\t]+(.+?)(?:[ \\t]+#+)?$");
    private static final Pattern LIST_ITEM = Pattern.compile("^([ \\t]*)(?:([-*+])|(\\d+)\\.)[ \\t]+(.+)$");
    private static final Pattern BLOCKQUOTE = Pattern.compile("^>[ \\t]?(.*)$");
    private static final Pattern GITHUB_ALERT =
            Pattern.compile("^\\[!(IMPORTANT|NOTE|TIP|WARNING|CAUTION)\\]$");
    private static final Pattern HORIZONTAL_RULE = Pattern.compile("^(?:-[ \\t]*){3,}$|^(?:\\*[ \\t]*){3,}$|^(?:_[ \\t]*){3,}$");
    private static final String INSTALL_SECTION_FOOTER =
            "两者功能、包名和正式签名相同，选择一个安装即可。";
    private static final int MAX_NOTES_LENGTH = 16_384;
    private static final int MAX_RELEASE_JSON_BYTES = 2 * 1024 * 1024;

    enum NoteBlockType { HEADING, BULLET, QUOTE, PARAGRAPH, DIVIDER }

    enum InlineStyle { PLAIN, BOLD, CODE }

    record InlineSpan(InlineStyle style, String text) {}

    record NoteBlock(NoteBlockType type, int level, String marker, List<InlineSpan> spans) {}

    final String tag;
    final String apkName;
    final String downloadUrl;
    final long size;
    final String notes;
    /** GitHub asset sha256 digest ("sha256:<hex>") when present; may be empty for Atom fallback. */
    final String sha256;

    private ReleaseUpdate(String tag, String apkName, String downloadUrl, long size, String notes) {
        this(tag, apkName, downloadUrl, size, notes, "");
    }

    private ReleaseUpdate(String tag, String apkName, String downloadUrl, long size, String notes,
            String sha256) {
        this.tag = tag;
        this.apkName = apkName;
        this.downloadUrl = downloadUrl;
        this.size = size;
        this.notes = notes != null ? notes : "";
        this.sha256 = normalizeSha256(sha256);
    }

    static String normalizeSha256(String raw) {
        return Digests.normalizeSha256(raw);
    }

    /** Downloads are allowed only when both an APK URL and a verified SHA-256 digest are present. */
    boolean isDownloadable() {
        return isDownloadable(downloadUrl, sha256, apkName);
    }

    static boolean isDownloadable(String downloadUrl, String sha256, String apkName) {
        return downloadUrl != null && apkName != null && !normalizeSha256(sha256).isEmpty();
    }

    static ReleaseUpdate check(String installedVersion) throws IOException, JSONException {
        return check(installedVersion, Config.defaultUpdateChannel());
    }

    /**
     * Checks the selected channel against this repository's GitHub Releases.
     * Stable channel accepts only non-prerelease stable tags; beta channel accepts every
     * non-draft release and returns the highest version (stable releases included).
     */
    static ReleaseUpdate check(String installedVersion, String channel) throws IOException, JSONException {
        try {
            return checkApi(installedVersion, channel);
        } catch (IOException | JSONException apiFailure) {
            DiagnosticLog.d(TAG, "GitHub API update check failed, trying Atom feed: " + apiFailure);
            return checkAtom(installedVersion, channel);
        }
    }

    private static ReleaseUpdate checkApi(String installedVersion, String channel) throws IOException, JSONException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(LATEST_URL).openConnection();
        try {
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "HyperDigest/" + installedVersion);
            try (InputStream input = connection.getInputStream()) {
                String json = new String(readBounded(input, MAX_RELEASE_JSON_BYTES), StandardCharsets.UTF_8);
                JSONArray releases = new JSONArray(json);
                String selected = Config.sanitizeUpdateChannel(channel);
                ReleaseUpdate newest = null;
                for (int i = 0; i < releases.length(); i++) {
                    JSONObject entry = releases.getJSONObject(i);
                    if (entry.optBoolean("draft")) continue;
                    String tag = entry.optString("tag_name", "");
                    if (!allowsRelease(tag, entry.optBoolean("prerelease"), selected)) continue;
                    ReleaseUpdate candidate;
                    try {
                        candidate = fromRelease(entry, installedVersion, selected);
                    } catch (JSONException unusable) {
                        continue;
                    }
                    if (candidate != null && (newest == null || compareTags(candidate.tag, newest.tag) > 0)) {
                        newest = candidate;
                    }
                }
                return newest;
            }
        } finally {
            connection.disconnect();
        }
    }

    private static ReleaseUpdate checkAtom(String installedVersion, String channel) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(ATOM_URL).openConnection();
        try {
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("Accept", "application/atom+xml, application/xml, text/xml");
            connection.setRequestProperty("User-Agent", "HyperDigest/" + installedVersion);
            String xml;
            try (InputStream input = connection.getInputStream()) {
                xml = new String(readBounded(input, MAX_RELEASE_JSON_BYTES), StandardCharsets.UTF_8);
            }
            String selected = Config.sanitizeUpdateChannel(channel);
            ReleaseUpdate newest = null;
            Matcher entries = ATOM_ENTRY.matcher(xml);
            while (entries.find()) {
                String body = entries.group(1);
                Matcher link = ATOM_LINK.matcher(body);
                if (!link.find()) continue;
                String tag = link.group(2);
                if (!allowsRelease(tag, false, selected)) continue;
                if (!isNewerTag(tag, installedVersion)) continue;
                String content = firstGroup(ATOM_CONTENT, body, "");
                String notes = cleanNotes(htmlToText(unescapeXml(content)));
                boolean debugInstalled = installedVersion.endsWith("-debug");
                String assetName = assetNameFor(tag, debugInstalled);
                String url = REPO_URL + "/releases/download/" + tag + "/" + assetName;
                ReleaseUpdate candidate = new ReleaseUpdate(tag, assetName, url, 0L, notes);
                if (newest == null || compareTags(tag, newest.tag) > 0) newest = candidate;
            }
            if (newest != null && newest.downloadUrl != null) {
                long size = contentLength(newest.downloadUrl);
                if (size > 0) {
                    newest = new ReleaseUpdate(newest.tag, newest.apkName,
                            newest.downloadUrl, size, newest.notes, newest.sha256);
                }
            }
            return newest;
        } finally {
            connection.disconnect();
        }
    }

    static byte[] readBounded(InputStream in, int cap) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > cap) throw new IOException("release metadata too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String firstGroup(Pattern pattern, String input, String fallback) {
        Matcher matcher = pattern.matcher(input);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    static String versionFromTag(String tag) {
        if (tag == null) return "";
        int dash = tag.indexOf('-');
        if (dash > 0 && tag.substring(0, dash).matches("\\d+")) return tag.substring(dash + 1);
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }

    static String assetNameFor(String tag, boolean debug) {
        return "HyperDigest-v" + versionFromTag(tag) + (debug ? "-debug.apk" : ".apk");
    }

    private static String unescapeXml(String value) {
        if (value == null) return "";
        return value.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    private static String htmlToText(String html) {
        if (html == null) return "";
        String text = html.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("(?i)</h[1-6]>", "\n")
                .replaceAll("<[^>]+>", "");
        return unescapeXml(text).replace('\u00a0', ' ')
                .replaceAll("\n{3,}", "\n\n").trim();
    }

    private static long contentLength(String url) {
        HttpURLConnection connection = null;
        try {
            java.net.URLConnection raw = new URL(url).openConnection();
            if (!(raw instanceof HttpURLConnection)) return 0L;
            connection = (HttpURLConnection) raw;
            connection.setInstanceFollowRedirects(true);
            connection.setRequestMethod("HEAD");
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(5_000);
            connection.setRequestProperty("User-Agent", "HyperDigest");
            int code = connection.getResponseCode();
            if (code >= 200 && code < 400) return Math.max(0L, connection.getContentLengthLong());
        } catch (Throwable ignored) {
        } finally {
            if (connection != null) connection.disconnect();
        }
        return 0L;
    }

    static boolean isStableTag(String tag) {
        if (tag == null) return false;
        Matcher matcher = VERSION.matcher(tag);
        if (!matcher.matches()) return false;
        String suffix = matcher.group(4);
        return suffix == null || suffix.isEmpty();
    }

    static boolean allowsRelease(String tag, boolean prerelease, String channel) {
        if (Config.UPDATE_CHANNEL_BETA.equals(Config.sanitizeUpdateChannel(channel))) return true;
        return !prerelease && isStableTag(tag);
    }

    /** Compares two release tags; a stable tag outranks a prerelease of the same version. */
    static int compareTags(String first, String second) {
        if (first == null || second == null) return 0;
        Matcher a = VERSION.matcher(first);
        Matcher b = VERSION.matcher(second);
        if (!a.matches() || !b.matches()) return 0;
        for (int part = 1; part <= 3; part++) {
            int cmp = Integer.compare(Integer.parseInt(a.group(part)), Integer.parseInt(b.group(part)));
            if (cmp != 0) return cmp;
        }
        String aSuffix = a.group(4);
        String bSuffix = b.group(4);
        boolean aPre = aSuffix != null && !aSuffix.isEmpty();
        boolean bPre = bSuffix != null && !bSuffix.isEmpty();
        if (!aPre && !bPre) return 0;
        if (!aPre) return 1;
        if (!bPre) return -1;
        return compareSuffix(aSuffix, bSuffix);
    }

    /**
     * Package-private for offline regression tests: whether the numeric version in {@code tag}
     * is newer than {@code installedVersion}. Malformed or unknown formats are not newer.
     */
    static boolean isNewerTag(String tag, String installedVersion) {
        if (tag == null || installedVersion == null) return false;
        Matcher latest = VERSION.matcher(tag);
        Matcher installed = INSTALLED_VERSION.matcher(installedVersion);
        if (!latest.matches() || !installed.matches()) return false;
        int difference = 0;
        for (int part = 1; part <= 3 && difference == 0; part++) {
            difference = Integer.compare(
                    Integer.parseInt(latest.group(part)), Integer.parseInt(installed.group(part)));
        }
        if (difference != 0) return difference > 0;
        String latestSuffix = latest.group(4);
        String installedSuffix = installed.group(4);
        boolean latestHasSuffix = latestSuffix != null && !latestSuffix.isEmpty();
        boolean installedHasSuffix = installedSuffix != null && !installedSuffix.isEmpty();
        if (!latestHasSuffix) return installedHasSuffix;
        if (!installedHasSuffix) return false;
        return compareSuffix(latestSuffix, installedSuffix) > 0;
    }

    private static int compareSuffix(String latest, String installed) {
        String a = latest.startsWith("-") ? latest.substring(1) : latest;
        String b = installed.startsWith("-") ? installed.substring(1) : installed;
        int ai = 0;
        int bi = 0;
        while (ai < a.length() && bi < b.length()) {
            char ac = a.charAt(ai);
            char bc = b.charAt(bi);
            boolean ad = Character.isDigit(ac);
            boolean bd = Character.isDigit(bc);
            if (ad && bd) {
                int ae = ai;
                while (ae < a.length() && Character.isDigit(a.charAt(ae))) ae++;
                int be = bi;
                while (be < b.length() && Character.isDigit(b.charAt(be))) be++;
                String an = a.substring(ai, ae).replaceFirst("^0+(?=.)", "");
                String bn = b.substring(bi, be).replaceFirst("^0+(?=.)", "");
                int cmp = an.length() != bn.length() ? Integer.compare(an.length(), bn.length())
                        : an.compareTo(bn);
                if (cmp != 0) return cmp;
                ai = ae;
                bi = be;
            } else if (Character.toLowerCase(ac) != Character.toLowerCase(bc)) {
                return Character.toLowerCase(ac) - Character.toLowerCase(bc);
            } else {
                ai++;
                bi++;
            }
        }
        return Integer.compare(a.length() - ai, b.length() - bi);
    }

    static ReleaseUpdate fromRelease(JSONObject release, String installedVersion, String channel)
            throws JSONException {
        String tag = release.getString("tag_name");
        if (release.getBoolean("draft")) {
            throw new JSONException("Expected a published release");
        }
        if (installedVersion == null) {
            throw new JSONException("Unrecognized release version");
        }
        if (!VERSION.matcher(tag).matches() || !INSTALLED_VERSION.matcher(installedVersion).matches()) {
            throw new JSONException("Unrecognized release version");
        }
        String selected = Config.sanitizeUpdateChannel(channel);
        if (!allowsRelease(tag, release.optBoolean("prerelease"), selected)) return null;
        if (!isNewerTag(tag, installedVersion)) return null;

        String rawBody = release.isNull("body") ? "" : release.optString("body", "");
        String notes = cleanNotes(rawBody);
        String expectedUrl = REPO_URL + "/releases/download/" + tag + "/";
        boolean debugInstalled = installedVersion.endsWith("-debug");
        ReleaseUpdate normal = null;
        ReleaseUpdate debug = null;
        JSONArray assets = release.getJSONArray("assets");
        for (int index = 0; index < assets.length(); index++) {
            JSONObject asset = assets.getJSONObject(index);
            String name = asset.optString("name");
            String url = asset.optString("browser_download_url");
            if (!name.endsWith(".apk") || name.contains("-unsigned")
                    || !"uploaded".equals(asset.optString("state"))
                    || !url.startsWith(expectedUrl) || asset.optLong("size") <= 0) continue;
            ReleaseUpdate candidate = new ReleaseUpdate(tag, name, url, asset.getLong("size"), notes,
                    asset.optString("digest", ""));
            if (name.contains("-debug")) {
                if (debug == null) debug = candidate;
            } else if (normal == null) {
                normal = candidate;
            }
        }
        if (debugInstalled && debug != null) return debug;
        if (normal != null) return normal;
        return new ReleaseUpdate(tag, null, null, 0, notes);
    }

    static String cleanNotes(String rawBody) {
        if (rawBody == null || rawBody.isEmpty()) return "";
        String normalized = rawBody.replace("\r\n", "\n").replace('\r', '\n');
        normalized = HTML_COMMENT.matcher(normalized).replaceAll("");
        String[] lines = normalized.split("\n", -1);
        List<String> kept = new ArrayList<>(lines.length);
        boolean skippingInstallSection = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (skippingInstallSection) {
                if (INSTALL_SECTION_FOOTER.equals(trimmed)) {
                    skippingInstallSection = false;
                    continue;
                }
                if (ANY_HEADING.matcher(trimmed).matches()) {
                    skippingInstallSection = false;
                } else {
                    continue;
                }
            }
            if (INSTALL_SECTION_HEADING.matcher(trimmed).matches()) {
                skippingInstallSection = true;
                continue;
            }
            kept.add(line);
        }
        int start = 0;
        while (start < kept.size() && kept.get(start).trim().isEmpty()) {
            start++;
        }
        int end = kept.size();
        while (end > start && kept.get(end - 1).trim().isEmpty()) {
            end--;
        }
        if (start >= end) return "";
        StringBuilder out = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) out.append('\n');
            out.append(kept.get(i));
        }
        if (out.length() > MAX_NOTES_LENGTH) {
            int cut = out.lastIndexOf("\n", MAX_NOTES_LENGTH);
            out.setLength(cut > MAX_NOTES_LENGTH / 2 ? cut : MAX_NOTES_LENGTH);
            out.append("\n…");
        }
        return out.toString();
    }

    static List<NoteBlock> parseNotes(String notes) {
        if (notes == null || notes.isEmpty()) return List.of();
        String[] lines = notes.split("\n", -1);
        List<NoteBlock> blocks = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        boolean inCodeFence = false;
        int firstNestedIndent = -1;

        for (int i = 0; i < lines.length; i++) {
            String rawLine = lines[i];
            String trimmed = rawLine.trim();
            if (trimmed.startsWith("```")) {
                flushParagraph(paragraph, blocks);
                inCodeFence = !inCodeFence;
                firstNestedIndent = -1;
                continue;
            }
            if (inCodeFence) {
                if (!trimmed.isEmpty()) {
                    blocks.add(new NoteBlock(NoteBlockType.PARAGRAPH, 1, null,
                            List.of(new InlineSpan(InlineStyle.CODE, trimmed))));
                }
                continue;
            }
            if (trimmed.isEmpty()) {
                flushParagraph(paragraph, blocks);
                continue;
            }
            if (HORIZONTAL_RULE.matcher(trimmed).matches()) {
                flushParagraph(paragraph, blocks);
                firstNestedIndent = -1;
                if (!blocks.isEmpty() && blocks.get(blocks.size() - 1).type() != NoteBlockType.DIVIDER) {
                    blocks.add(new NoteBlock(NoteBlockType.DIVIDER, 0, null, List.of()));
                }
                continue;
            }
            Matcher heading = ANY_HEADING.matcher(trimmed);
            if (heading.matches()) {
                flushParagraph(paragraph, blocks);
                firstNestedIndent = -1;
                int level = heading.group(1).length();
                blocks.add(new NoteBlock(NoteBlockType.HEADING, level, null,
                        parseInline(heading.group(2).trim())));
                continue;
            }
            Matcher quote = BLOCKQUOTE.matcher(trimmed);
            if (quote.matches()) {
                flushParagraph(paragraph, blocks);
                firstNestedIndent = -1;
                String quoteText = quote.group(1).trim();
                if (quoteText.isEmpty()) continue;
                Matcher alert = GITHUB_ALERT.matcher(quoteText);
                if (alert.matches()) {
                    String label = alertLabel(alert.group(1));
                    List<InlineSpan> spans = new ArrayList<>();
                    spans.add(new InlineSpan(InlineStyle.BOLD, label));
                    if (i + 1 < lines.length) {
                        Matcher nextQuote = BLOCKQUOTE.matcher(lines[i + 1].trim());
                        if (nextQuote.matches()) {
                            String nextBody = nextQuote.group(1).trim();
                            if (!nextBody.isEmpty() && !GITHUB_ALERT.matcher(nextBody).matches()
                                    && !LIST_ITEM.matcher(nextBody).matches()) {
                                spans.add(new InlineSpan(InlineStyle.PLAIN, Messages.SEPARATOR.get()));
                                spans.addAll(parseInline(nextBody));
                                i++;
                            }
                        }
                    }
                    blocks.add(new NoteBlock(NoteBlockType.QUOTE, 0, null, mergeAdjacentSpans(spans)));
                } else {
                    if (quoteText.startsWith("- ") || quoteText.startsWith("* ")) {
                        quoteText = "• " + quoteText.substring(2).trim();
                    }
                    blocks.add(new NoteBlock(NoteBlockType.QUOTE, 0, null, parseInline(quoteText)));
                }
                continue;
            }
            Matcher listItem = LIST_ITEM.matcher(rawLine);
            if (listItem.matches()) {
                flushParagraph(paragraph, blocks);
                int indent = countIndentSpaces(listItem.group(1));
                int level;
                if (indent == 0) {
                    level = 0;
                    firstNestedIndent = -1;
                } else {
                    if (firstNestedIndent < 0 || indent <= firstNestedIndent) {
                        firstNestedIndent = indent;
                        level = 1;
                    } else {
                        level = 2;
                    }
                }
                String ordered = listItem.group(3);
                String marker = ordered != null ? ordered + "." : null;
                blocks.add(new NoteBlock(NoteBlockType.BULLET, level, marker,
                        parseInline(listItem.group(4).trim())));
                continue;
            }
            firstNestedIndent = -1;
            if (paragraph.length() > 0) paragraph.append('\n');
            paragraph.append(trimmed);
        }
        flushParagraph(paragraph, blocks);
        while (!blocks.isEmpty() && blocks.get(blocks.size() - 1).type() == NoteBlockType.DIVIDER) {
            blocks.remove(blocks.size() - 1);
        }
        return List.copyOf(blocks);
    }

    private static void flushParagraph(StringBuilder paragraph, List<NoteBlock> blocks) {
        if (paragraph.length() == 0) return;
        blocks.add(new NoteBlock(NoteBlockType.PARAGRAPH, 0, null, parseInline(paragraph.toString())));
        paragraph.setLength(0);
    }

    private static int countIndentSpaces(String indent) {
        int spaces = 0;
        for (int i = 0; i < indent.length(); i++) {
            spaces += indent.charAt(i) == '\t' ? 2 : 1;
        }
        return spaces;
    }

    private static String alertLabel(String kind) {
        return switch (kind) {
            case "IMPORTANT" -> Messages.IMPORTANT.get();
            case "NOTE" -> Messages.NOTE.get();
            case "TIP" -> Messages.TIP.get();
            case "WARNING" -> Messages.WARNING.get();
            case "CAUTION" -> Messages.CAUTION.get();
            default -> kind;
        };
    }

    static List<InlineSpan> parseInline(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<InlineSpan> spans = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int n = text.length();
        int i = 0;
        while (i < n) {
            char ch = text.charAt(i);
            if (ch == '\\' && i + 1 < n && isMarkdownEscapable(text.charAt(i + 1))) {
                plain.append(text.charAt(i + 1));
                i += 2;
                continue;
            }
            if (ch == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i + 1) {
                    flushPlain(plain, spans);
                    spans.add(new InlineSpan(InlineStyle.CODE, text.substring(i + 1, end)));
                    i = end + 1;
                    continue;
                }
            }
            if (ch == '!' && i + 1 < n && text.charAt(i + 1) == '[') {
                int[] linkBounds = findMarkdownLink(text, i + 1);
                if (linkBounds != null) {
                    String alt = text.substring(i + 2, linkBounds[0]);
                    if (!alt.isEmpty()) {
                        flushPlain(plain, spans);
                        spans.addAll(parseInline(alt));
                    }
                    i = linkBounds[1] + 1;
                    continue;
                }
            }
            if (ch == '[') {
                int[] linkBounds = findMarkdownLink(text, i);
                if (linkBounds != null) {
                    String label = text.substring(i + 1, linkBounds[0]);
                    if (!label.isEmpty()) {
                        flushPlain(plain, spans);
                        spans.addAll(parseInline(label));
                    }
                    i = linkBounds[1] + 1;
                    continue;
                }
            }
            if (ch == '*' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = findClosingDoubleDelimiter(text, i + 2, '*');
                if (end > i + 2) {
                    flushPlain(plain, spans);
                    appendBoldSpans(text.substring(i + 2, end), spans);
                    i = end + 2;
                    continue;
                }
            }
            if (ch == '_' && i + 1 < n && text.charAt(i + 1) == '_'
                    && (i == 0 || !isWordChar(text.charAt(i - 1)))) {
                int end = findClosingDoubleDelimiter(text, i + 2, '_');
                if (end > i + 2 && (end + 2 >= n || !isWordChar(text.charAt(end + 2)))) {
                    flushPlain(plain, spans);
                    appendBoldSpans(text.substring(i + 2, end), spans);
                    i = end + 2;
                    continue;
                }
            }
            if (ch == '~' && i + 1 < n && text.charAt(i + 1) == '~') {
                int end = findClosingDoubleDelimiter(text, i + 2, '~');
                if (end > i + 2) {
                    flushPlain(plain, spans);
                    spans.addAll(parseInline(text.substring(i + 2, end)));
                    i = end + 2;
                    continue;
                }
            }
            plain.append(ch);
            i++;
        }
        flushPlain(plain, spans);
        return mergeAdjacentSpans(spans);
    }

    private static void appendBoldSpans(String inner, List<InlineSpan> out) {
        for (InlineSpan span : parseInline(inner)) {
            if (span.style() == InlineStyle.PLAIN) {
                out.add(new InlineSpan(InlineStyle.BOLD, span.text()));
            } else {
                out.add(span);
            }
        }
    }

    private static void flushPlain(StringBuilder plain, List<InlineSpan> spans) {
        if (plain.length() == 0) return;
        spans.add(new InlineSpan(InlineStyle.PLAIN, plain.toString()));
        plain.setLength(0);
    }

    private static List<InlineSpan> mergeAdjacentSpans(List<InlineSpan> raw) {
        if (raw.size() <= 1) return List.copyOf(raw);
        List<InlineSpan> merged = new ArrayList<>(raw.size());
        for (InlineSpan span : raw) {
            if (span.text().isEmpty()) continue;
            if (!merged.isEmpty()) {
                InlineSpan last = merged.get(merged.size() - 1);
                if (last.style() == span.style() && span.style() != InlineStyle.CODE) {
                    merged.set(merged.size() - 1, new InlineSpan(last.style(), last.text() + span.text()));
                    continue;
                }
            }
            merged.add(span);
        }
        return List.copyOf(merged);
    }

    private static int findClosingDoubleDelimiter(String text, int from, char delim) {
        int n = text.length();
        boolean inCode = false;
        for (int i = from; i + 1 < n; i++) {
            char ch = text.charAt(i);
            if (ch == '\\') {
                i++;
                continue;
            }
            if (ch == '`') {
                inCode = !inCode;
                continue;
            }
            if (!inCode && ch == delim && text.charAt(i + 1) == delim) {
                return i;
            }
        }
        return -1;
    }

    private static int[] findMarkdownLink(String text, int openBracket) {
        int n = text.length();
        int closeBracket = -1;
        int depth = 0;
        for (int i = openBracket; i < n; i++) {
            char ch = text.charAt(i);
            if (ch == '\\') {
                i++;
                continue;
            }
            if (ch == '[') {
                depth++;
            } else if (ch == ']') {
                depth--;
                if (depth == 0) {
                    closeBracket = i;
                    break;
                }
            }
        }
        if (closeBracket < 0 || closeBracket + 1 >= n || text.charAt(closeBracket + 1) != '(') {
            return null;
        }
        int parenDepth = 0;
        for (int i = closeBracket + 1; i < n; i++) {
            char ch = text.charAt(i);
            if (ch == '\n' || Character.isWhitespace(ch)) {
                return null;
            }
            if (ch == '(') {
                parenDepth++;
            } else if (ch == ')') {
                parenDepth--;
                if (parenDepth == 0) {
                    return i > closeBracket + 2 ? new int[]{closeBracket, i} : null;
                }
            }
        }
        return null;
    }

    private static boolean isMarkdownEscapable(char ch) {
        return ch == '\\' || ch == '`' || ch == '*' || ch == '_'
                || ch == '[' || ch == ']' || ch == '~';
    }

    private static boolean isWordChar(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9');
    }

    enum DownloadState { QUEUED, IN_PROGRESS, ALREADY_DOWNLOADED, INTEGRITY_FAILED }

    static synchronized DownloadState download(Context context, ReleaseUpdate update) throws IOException {
        if (update.downloadUrl == null || update.apkName == null) {
            throw new IOException("No APK download available");
        }
        if (update.sha256.isEmpty()) {
            throw new IOException("Missing SHA-256 digest for update");
        }
        DownloadManager manager = context.getSystemService(DownloadManager.class);
        if (manager == null) throw new IOException("Download manager unavailable");
        DownloadManager.Query query = new DownloadManager.Query().setFilterByStatus(
                DownloadManager.STATUS_PENDING | DownloadManager.STATUS_PAUSED
                        | DownloadManager.STATUS_RUNNING | DownloadManager.STATUS_SUCCESSFUL);
        try (Cursor downloads = manager.query(query)) {
            while (downloads != null && downloads.moveToNext()) {
                if (!update.downloadUrl.equals(downloads.getString(downloads.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_URI)))) continue;
                int status = downloads.getInt(downloads.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                if (status != DownloadManager.STATUS_SUCCESSFUL) return DownloadState.IN_PROGRESS;
                long id = downloads.getLong(downloads.getColumnIndexOrThrow(DownloadManager.COLUMN_ID));
                try (ParcelFileDescriptor file = manager.openDownloadedFile(id)) {
                    if (file != null) {
                        if (update.verifyDownloadedFile(manager, id)) {
                            return DownloadState.ALREADY_DOWNLOADED;
                        }
                        manager.remove(id);
                        return DownloadState.INTEGRITY_FAILED;
                    }
                } catch (FileNotFoundException ignored) {
                }
            }
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(update.downloadUrl))
                .setTitle(update.apkName)
                .setMimeType("application/vnd.android.package-archive")
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, update.apkName)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        if (manager.enqueue(request) < 0) throw new IOException("Could not enqueue APK");
        return DownloadState.QUEUED;
    }

    boolean verifyDownloadedFile(DownloadManager manager, long downloadId) {
        if (sha256.isEmpty()) return false;
        try (ParcelFileDescriptor descriptor = manager.openDownloadedFile(downloadId)) {
            if (descriptor == null) return false;
            try (java.io.FileInputStream in = new java.io.FileInputStream(descriptor.getFileDescriptor())) {
                return verifySha256(in);
            }
        } catch (Exception failure) {
            DiagnosticLog.w(TAG, "Could not verify downloaded update", failure);
            return false;
        }
    }

    /** Pure digest check: fails closed when no expected digest is present. */
    static boolean verifySha256(InputStream content, String expectedSha256) {
        String expected = normalizeSha256(expectedSha256);
        if (expected.isEmpty()) return false;
        try {
            return expected.equals(Digests.sha256Hex(content));
        } catch (Exception failure) {
            return false;
        }
    }

    private boolean verifySha256(InputStream content) throws IOException {
        return verifySha256(content, sha256);
    }
}
