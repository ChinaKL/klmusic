package com.klmusic.app.data;

import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.widget.Toast;

/** Strict-alignment lyrics loader (2.9.30).
* User rule: 歌名歌手必须对标, 原唱必须原唱; niche songs should get
* lyrics via more sources, but a non-aligned candidate must never be
* shown (宁可暂无歌词, 不串歌).
*
* Why lyrics were wrong before (structural, verified in code):
* - Song comes from Kuwo with an exact rid, but lyrics were found by
* title+artist text search on Netease/Kugou only.
* - normLyric stripped bracket suffixes, so DJ/Live/concert variants
* normalised into the original title.
* - Artist partial-match (20) + title exact (60) passed the strict
* line; duration was only a weak -10 penalty.
* - Netease was tried first and truncated the search: any passing
* Netease candidate blocked a perfect Kugou candidate.
* - Only the single best candidate was fetched; empty/instrumental/
* mis-timed lyrics were never validated or retried.
*
* This loader:
* 1. Kuwo rid exact source first (songinfoandlrc; identity is the rid
* itself, songinfo title/artist checked when present). From the
* test egress this endpoint returns 音乐查询失败 (region), so it
* is a short-timeout attempt with logging, not a dependency.
* 2. Netease + Kugou candidates merged into ONE ranking. Niche
* coverage: search limit 20, and if title+artist yields no strict
* candidate, a second title-only search per source (artist
* formatting must not hide the song), deduped by source+id.
* 3. Strict gate for every text candidate, all required:
* title exact WITH bracket suffix kept (full/half-width brackets
* unified), artist exact (split on /、,&+·•；;, bracket alias
* stripped), duration |diff| <= 5s when both durations known.
* 4. Top 3 ranked candidates fetched in order; lyric content
* validated (timed lines >= 3, [offset:] applied, last line not
* beyond song end +15s and not before 50% of the song, not an
* instrumental placeholder). Fail -> next candidate.
* 5. Diagnostic playlog: song identity, per-source candidate count
* and gate verdicts, selected source, reject reasons.
*/
public final class kllyrics {
private kllyrics() {}

// Soft-fix A (zombie threads): load() runs a long chain of network
// calls on the caller's thread; when the song changes the old load
// kept going to completion (up to ~40s of sequential timeouts) and
// stacked up behind every skip. Now each load() takes a generation;
// a newer load supersedes the old one, disconnects its in-flight
// HTTP connection, and checkpoints between every network call abort
// it. A 25s overall deadline also caps the chain. Reflective
// Netease calls cannot be interrupted, but the checkpoint right
// after them stops any further work.
private static final java.util.concurrent.atomic.AtomicInteger GEN =
new java.util.concurrent.atomic.AtomicInteger(0);
private static volatile HttpURLConnection activeConn = null;
private static volatile long deadlineMs = 0L;
private static boolean stale(int gen) {
return gen != GEN.get() || System.currentTimeMillis() > deadlineMs;
}

private static final String UA =
"Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 " +
"(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

private static void log(String s) {
try {
Class<?> c = Class.forName("com.klmusic.app.data.klplaylog");
Method m = c.getMethod("log", String.class);
m.setAccessible(true);
m.invoke(null, s);
} catch (Throwable ignored) {}
}
// 3.0.13 klauth gates (smali hooks call Lklauth; directly;
// this source mirror goes through reflection because a named
// package cannot reference the root package). Fail-closed.
private static boolean authGate(String method) {
try {
Class<?> c = Class.forName("klauth");
Object v = c.getMethod(method).invoke(null);
return Boolean.TRUE.equals(v);
} catch (Throwable t) { return false; }
}
private static boolean authVariant(String normalized) {
try {
Class<?> c = Class.forName("klauth");
Object v = c.getMethod("isVariantWord", String.class)
        .invoke(null, normalized);
return Boolean.TRUE.equals(v);
} catch (Throwable t) { return false; }
}
private static int authTolerance() {
try {
Class<?> c = Class.forName("klauth");
Object v = c.getMethod("lyricsToleranceSec").invoke(null);
return v instanceof Number ? ((Number) v).intValue() : 15;
} catch (Throwable t) { return 15; }
}
private static Object call(Object o, String m, Class<?>[] t, Object... a) throws Exception {
Method mm = o.getClass().getMethod(m, t);
mm.setAccessible(true);
return mm.invoke(o, a);
}
private static String str(Object o, String m) {
try { Object v = call(o, m, new Class<?>[0]); return v == null? "": v.toString();}
catch (Throwable t) { return "";}
}
private static long lng(Object o, String m) {
try { return ((Number) call(o, m, new Class<?>[0])).longValue();}
catch (Throwable t) { return 0;}
}

// ---------- normalisation ----------
/** Title norm KEEPS bracket suffix content; brackets unified to (). */
/** 3.0.3 item 30: bracket unification shared with host
 * PlaybackResolver.normalize (smali calls this) and klresolve,
 * so full/half-width brackets judge identically everywhere. */
public static String unifyBrackets(String s) {
if (s == null) return "";
return s.replace('\uFF08', '(').replace('\uFF09', ')')
             .replace('\u3010', '(').replace('\u3011', ')')
.replace('[', '(').replace(']', ')')
.replace('{', '(').replace('}', ')');
}
static String normTitle(String s) {
if (s == null) return "";
s = unifyBrackets(s.toLowerCase(Locale.ROOT))
.replace("&nbsp;", " ");
StringBuilder b = new StringBuilder();
for (int i = 0; i < s.length(); i++) {
char ch = s.charAt(i);
if (Character.isLetterOrDigit(ch) || ch == '(' || ch == ')') b.append(ch);
}
return b.toString();
}
/** Artist norm strips bracket alias, e.g. 菲菲公主（陆绮菲） -> 菲菲公主. */
static String normArtist(String s) {
if (s == null) return "";
s = s.toLowerCase(Locale.ROOT).replace("&nbsp;", " ");
        s = s.replaceAll("[(\\[\\uFF08\\u3010<][^)\\]\\uFF09\\u3011>]*[)\\]\\uFF09\\u3011>]", "");
StringBuilder b = new StringBuilder();
for (int i = 0; i < s.length(); i++) {
char ch = s.charAt(i);
if (Character.isLetterOrDigit(ch)) b.append(ch);
}
return b.toString();
}

// 2.9.132 core-title fallback: playlist titles often carry film/TV
// suffixes (e.g. 倒带-《求婚事务所》电视剧插曲) while sources list
// the plain title 倒带; strict exact rejected every candidate ->
// no lyrics / no playback for originals. Core strips ONLY film/TV
// suffixes. Forbidden variant markers (live/concert/DJ/remix/cover)
// disable core stripping entirely, so variants never pass as original.
// Variant markers (3.0.2 item 16, expanded; shared with klresolve
// playback via same-package call -- one list, no drift). User rule
// for lyrics: no variant word -> pass, variant word -> strict block.
// Playback full-original rule uses the same list to disable
// core-title stripping.
static boolean forbiddenVariant(String s){
 if(s==null) return false;
 String n=normTitle(s);
 // 3.0.13: server-pushed variant words, additive only.
 if (authVariant(n)) return true;
 return n.contains("live")||n.contains("concert")||n.contains("dj")
  ||n.contains("remix")||n.contains("cover")||n.contains("acoustic")
  ||n.contains("instrumental")||n.contains("karaoke")
  ||n.contains("piano")||n.contains("sped")||n.contains("slowed")
  ||n.contains("reverb")||n.contains("nightcore")
  ||n.contains("\u6f14\u5531\u4f1a")||n.contains("\u7ffb\u5531")
  ||n.contains("\u4f34\u594f")||n.contains("\u4f24\u611f")
  ||n.contains("\u52a0\u901f")||n.contains("\u6162\u901f")
  ||n.contains("\u53d8\u901f")||n.contains("\u6c1b\u56f4")
  ||n.contains("\u8bd5\u542c")||n.contains("\u7247\u6bb5")
  ||n.contains("\u7eaf\u97f3\u4e50")||n.contains("\u6e05\u5531")
  ||n.contains("\u73b0\u573a")||n.contains("\u94a2\u7434")
  ||n.contains("\u5973\u58f0")||n.contains("\u7537\u58f0")
  ||n.contains("\u7ae5\u58f0")||n.contains("\u5408\u5531")
  ||n.contains("\u72ec\u5531")||n.contains("\u4f34\u594f\u5e26")
  ||n.contains("\u94c3\u58f0")||n.contains("\u526a\u8f91")
  ||n.contains("\u8282\u9009")||n.contains("\u4e32\u70e7")
  ||n.contains("\u6df7\u526a")||n.contains("\u6a21\u4eff")
  ||n.contains("\u4eff\u5531")||n.contains("\u7535\u97f3")
  ||n.contains("\u591c\u5e97")||n.contains("\u6162\u6447")
  ||n.contains("\u6296\u97f3")||n.contains("\u5347\u8c03")
  ||n.contains("\u964d\u8c03")||n.contains("\u964d\u901f")
  ||n.contains("\u500d\u901f")||n.contains("\u65b0\u7248")
  ||n.contains("\u91cd\u5236")||n.contains("\u7eaa\u5ff5\u7248")
  ||n.contains("\u7279\u522b\u7248")||n.contains("\u9650\u5b9a\u7248")
  ||n.contains("\u8c6a\u534e\u7248")||n.contains("\u7cbe\u88c5\u7248")
  ||n.contains("\u539f\u5531")&&n.contains("\u7248")
  ||n.contains("\u6bcd\u5e26")||n.contains("\u5f55\u97f3\u5ba4");
}
static boolean filmSuffix(String s){
 return s.contains("\u63d2\u66f2")||s.contains("\u4e3b\u9898\u66f2")
  ||s.contains("\u7247\u5934")||s.contains("\u7247\u5c3e")
  ||s.contains("\u7535\u89c6\u5267")||s.contains("\u7535\u5f71")
  ||s.contains("\u52a8\u753b")||s.contains("\u52a8\u6f2b")
  ||s.contains("\u539f\u58f0")
  // 3.0.3 item 30: "ost" as a word only -- contains("ost")
  // matched lost/ghost/cost and stripped real title tails.
  ||java.util.regex.Pattern.compile("(?i)(^|[^a-z])ost([^a-z]|$)")
        .matcher(s).find()
  ||s.contains("\u300a");
}
static String coreTitleRaw(String s){
 if(s==null) return "";
 String t=s.trim();
 if(forbiddenVariant(t)) return t;
 for(int i=0;i<3;i++){
  String u=t.replaceAll("[\\s\\-\\u2013\\u2014_]+$","");
  // trailing bracket film suffix
  java.util.regex.Matcher m=java.util.regex.Pattern.compile(
   "[\\(\\[\\uFF08\\u3010]([^\\(\\)\\[\\]\\uFF08\\uFF09\\u3010\\u3011]*)[\\)\\]\\uFF09\\u3011]\\s*$").matcher(u);
  if(m.find()&&filmSuffix(m.group(1))&&!forbiddenVariant(m.group(1))){
   t=u.substring(0,m.start()).trim(); continue;
  }
  int dash=Math.max(u.lastIndexOf('-'),Math.max(u.lastIndexOf('\u2013'),u.lastIndexOf('\u2014')));
  if(dash>0){
   String tail=u.substring(dash+1);
   if(filmSuffix(tail)&&!forbiddenVariant(tail)){ t=u.substring(0,dash).trim(); continue; }
  }
  int book=u.indexOf('\u300a');
  if(book>0&&filmSuffix(u.substring(book))){ t=u.substring(0,book).trim(); continue; }
  t=u; break;
 }
 return t;
}
static String coreTitle(String s){ return normTitle(coreTitleRaw(s)); }
static boolean titleAligned(String a,String b){
 if(normTitle(a).equals(normTitle(b))) return true;
 String ca=coreTitle(a),cb=coreTitle(b);
 return !ca.isEmpty()&&ca.equals(cb);
}

static List<String> artistTokens(String s) {
List<String> out = new ArrayList<String>();
if (s == null) return out;
        String[] parts = s.split("[/\\u3001,&+\\u00B7\\u2022\\uFF1B;]|(?i)\\bfeat\\.?\\b|(?i)\\bft\\.?\\b");
for (String p: parts) {
String n = normArtist(p);
if (!n.isEmpty() &&!out.contains(n)) out.add(n);
}
return out;
}
static boolean artistExact(String songArtist, String candArtist) {
List<String> a = artistTokens(songArtist);
List<String> b = artistTokens(candArtist);
if (a.isEmpty() || b.isEmpty()) return false;
for (String x: a) if (b.contains(x)) return true;
return false;
}
// 3.0.0 user rule: lyrics not too strict. Artist roughly same:
// token containment either way (alias/case/extra suffix), min len 2.
static boolean artistLoose(String songArtist, String candArtist) {
if (artistExact(songArtist, candArtist)) return true;
List<String> a = artistTokens(songArtist);
List<String> b = artistTokens(candArtist);
for (String x: a) for (String y: b) {
// 3.0.3 item 29: containment needs a length ratio >= 0.6.
// A 2-char name contained in a 4+ char name is a different
// artist too often (串歌手); user loosening kept for
// near-equal aliases/suffixes.
int lo = Math.min(x.length(), y.length());
int hi = Math.max(x.length(), y.length());
if (lo >= 2 && lo * 5 >= hi * 3 && (x.contains(y) || y.contains(x))) return true;
}
return false;
}
// Title core with ALL bracket suffixes stripped (non-variant only,
// variant check runs before this in gateReason).
static String bareTitle(String s) {
String n = normTitle(s);
StringBuilder b = new StringBuilder();
int depth = 0;
for (int i = 0; i < n.length(); i++) {
char ch = n.charAt(i);
if (ch == '(') depth++;
else if (ch == ')') { if (depth > 0) depth--; }
else if (depth == 0) b.append(ch);
}
return b.toString();
}
static boolean titleLoose(String a, String b) {
if (titleAligned(a, b)) return true;
String ba = bareTitle(coreTitleRaw(a)), bb = bareTitle(coreTitleRaw(b));
if (ba.isEmpty() || !ba.equals(bb)) return false;
// Bracket suffixes are stripped for the bare compare, so the
// suffix itself must still be compared: a non-film suffix carrying
// a variant word (钢琴版/女声版/现场版...) on either side blocks,
// while a suffix with no variant word passes (user lyrics rule:
// 无变体词放行、变体严拦). Film/TV suffixes already handled by
// coreTitleRaw above.
return !forbiddenVariant(a) && !forbiddenVariant(b);
}

// ---------- candidate ----------
static final class Cand {
String source, title, artist, id, accesskey;
int durSec; // 0 = unknown
int diff = 9999; // |songDur - durSec| when both known
String gate = "";
Cand(String source, String title, String artist, int durSec, String id, String accesskey) {
this.source = source; this.title = title; this.artist = artist;
this.durSec = durSec; this.id = id; this.accesskey = accesskey;
}
String key() { return source + "|" + id;}
String describe() {
return source + " [" + title + "/" + artist + "/" + durSec + "s] " + gate;
}
}

/** 3.0.0 user rule: title core + artist roughly same passes;
 *  only variant markers (DJ/Remix/伤感版/Live/翻唱...) strict-block
 *  to avoid wrong version; duration diff <=15s or unknown passes.
 *  Playback full-original rule unchanged (klresolve, not here). */
static String gateReason(String sTitle, String sArtist, int sDur, Cand c) {
boolean sVar = forbiddenVariant(sTitle) || forbiddenVariant(sArtist);
boolean cVar = forbiddenVariant(c.title) || forbiddenVariant(c.artist);
if (cVar && !sVar) return "reject-variant";
if (sVar && !cVar && !titleAligned(sTitle, c.title)) return "reject-variant-missing";
if (!titleLoose(sTitle, c.title)) return "reject-title";
if (!artistLoose(sArtist, c.artist)) return "reject-artist";
if (sDur > 0 && c.durSec > 0) {
c.diff = Math.abs(sDur - c.durSec);
if (c.diff > authTolerance()) return "reject-duration diff=" + c.diff;
} else {
// 3.0.3 item 29: unknown duration still passes (user
// loosening) but is marked diff=-1 so voting/sorting
// demotes it below known-duration candidates.
c.diff = -1;
}
return null;
}

/** 3.0.3 item 30: host PlaybackResolver rankedMatches tie
 * break -- fold duration diff into the score as a tiny
 * penalty so equal scores prefer the closer duration instead
 * of first-come. diff<0 (unknown) demotes below any known. */
public static double durationTie(double score, int diff) {
// Bonus form: host filter is score>=4 exactly (title 3 +
// artist 1), so a penalty would reject every candidate.
// Closer duration = larger bonus; unknown = no bonus.
if (diff < 0) return score;
return score + (30 - Math.min(diff, 30)) * 0.001;
}

// ---------- http ----------
private static String httpGet(String url, int timeoutMs, int gen) {
if (stale(gen)) return null;
long remain = deadlineMs - System.currentTimeMillis();
if (remain <= 0) return null;
timeoutMs = (int) Math.min(timeoutMs, Math.max(500L, remain));
HttpURLConnection conn = null;
InputStream in = null;
try {
conn = (HttpURLConnection) new URL(url).openConnection();
activeConn = conn;
if (stale(gen)) return null;
conn.setConnectTimeout(timeoutMs);
conn.setReadTimeout(timeoutMs);
conn.setRequestProperty("User-Agent", UA);
conn.setRequestProperty("Referer", "https://m.kuwo.cn/");
if (conn.getResponseCode()!= 200) return null;
in = conn.getInputStream();
ByteArrayOutputStream bos = new ByteArrayOutputStream();
byte[] buf = new byte[8192];
int n;
while ((n = in.read(buf)) > 0) {
bos.write(buf, 0, n);
// Soft-fix B: oversize = truncated JSON; fail source, do not parse partial.
if (bos.size() > 2 * 1024 * 1024) return null;
if (stale(gen)) return null;
}
return new String(bos.toByteArray(), "UTF-8");
} catch (Throwable t) {
return null;
} finally {
if (in!= null) try { in.close(); } catch (Throwable ignored) {}
if (conn!= null) conn.disconnect();
if (activeConn == conn) activeConn = null;
}
}
private static String enc(String s) {
try { return URLEncoder.encode(s, "UTF-8");} catch (Throwable t) { return s;}
}

// ---------- LRC parse + content validation ----------
static final class Line {
long timeMs; String text;
Line(long t, String x) { timeMs = t; text = x;}
}
private static final Pattern TS =
Pattern.compile("\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
private static final Pattern OFFSET =
Pattern.compile("(?i)\\[offset:\\s*([+-]?\\d+)\\s*\\]");

static List<Line> parseLrc(String lrc) {
List<Line> out = new ArrayList<Line>();
if (lrc == null) return out;
long offset = 0;
Matcher om = OFFSET.matcher(lrc);
if (om.find()) {
try { offset = Long.parseLong(om.group(1));} catch (Throwable ignored) {}
}
for (String raw0: lrc.split("\n")) {
String raw = raw0.replace("\r", "");
// strip word-level tags <mm:ss.xx> some sources embed in text
raw = raw.replaceAll("<\\d{1,2}:\\d{1,2}(?:[.:]\\d{1,3})?>", "");
Matcher m = TS.matcher(raw);
List<Long> times = new ArrayList<Long>();
int lastEnd = -1;
while (m.find()) {
long min = Long.parseLong(m.group(1));
long sec = Long.parseLong(m.group(2));
long frac = 0;
String f = m.group(3);
if (f!= null &&!f.isEmpty()) {
frac = Long.parseLong(f);
if (f.length() == 1) frac *= 100;
else if (f.length() == 2) frac *= 10;
}
times.add(min * 60000 + sec * 1000 + frac);
lastEnd = m.end();
}
if (times.isEmpty() || lastEnd < 0) continue;
String text = raw.substring(lastEnd).trim();
if (text.isEmpty()) continue;
for (long t: times) {
long adj = t - offset;
if (adj < 0) adj = 0;
out.add(new Line(adj, text));
}
}
Collections.sort(out, new Comparator<Line>() {
public int compare(Line a, Line b) {
return a.timeMs < b.timeMs? -1: (a.timeMs == b.timeMs? 0: 1);
}
});
return out;
}

/** Returns null if content is plausible for this song, else reason. */
static boolean excerptMarker(String x) {
if (x == null) return false;
String[] kw = {"片段", "试听", "秒版", "变速", "0.8x", "1.25x", "1.5x",
"加速版", "慢速版", "节选", "剪辑", "副歌版", "高潮版",
"铃声版", "秒", "倍速", "0.75x", "0.9x", "slowed", "sped"};
String low = x.toLowerCase(Locale.ROOT);
for (String k : kw) if (low.contains(k)) return true;
return false;
}
static boolean lrcExcerpt(String lrc, String songTitle) {
if (lrc == null || excerptMarker(songTitle)) return false;
String low = lrc.toLowerCase(Locale.ROOT);
for (String tag : new String[]{"[ti:", "[ar:", "[al:"}) {
int ti = low.indexOf(tag);
if (ti >= 0) {
int end = lrc.indexOf(']', ti);
if (end > ti && excerptMarker(lrc.substring(ti, end))) return true;
}
}
return false;
}
static String contentReason(List<Line> lines, int songDurSec) {
return contentReason(lines, songDurSec, "");
}
static String contentReason(List<Line> lines, int songDurSec, String songTitle) {
// 3.0.31: excerpt LRC (43s 0.8x clip) carries the marker only
// in its [ti:] tag / title line while the candidate title is
// the plain song name; it swept chorus lyrics over the intro.
if (!excerptMarker(songTitle) && lines != null) {
int chk = Math.min(5, lines.size());
for (int i = 0; i < chk; i++) {
String t = lines.get(i).text;
if ((isCredit(t) || t.contains(" - ")) && excerptMarker(t))
return "content-excerpt-marker";
}
}
if (lines == null || lines.size() < 3) return "content-lines=" + (lines == null? 0: lines.size());
boolean allPlaceholder = true;
for (Line l: lines) {
String x = l.text;
if (!(x.contains("纯音乐") || x.contains("暂无歌词") || x.contains("无歌词"))) {
allPlaceholder = false; break;
}
}
if (allPlaceholder) return "content-instrumental-placeholder";
if (songDurSec > 0) {
long last = lines.get(lines.size() - 1).timeMs;
long durMs = songDurSec * 1000L;
if (last > durMs + 15000) return "content-last-after-end last=" + last / 1000 + "s";
if (last < durMs / 2) return "content-last-too-early last=" + last / 1000 + "s";
}
return null;
}

private static List<Object> toLyricLines(List<Line> lines) throws Exception {
Class<?> cls = Class.forName("com.klmusic.app.data.LyricLine");
Constructor<?> ctor = cls.getConstructor(long.class, String.class);
ctor.setAccessible(true);
List<Object> out = new ArrayList<Object>();
for (Line l: lines) out.add(ctor.newInstance(l.timeMs, l.text));
return out;
}


// ---------- per-song offset memory (2.9.133) ----------
// Lyric files themselves carry random timing error (fast/slow per
// song). Cross-source voting picks the consensus timeline; this
// per-rid offset lets the user nudge a song that is still off and
// have it remembered. Display-only: line times shifted on load.
private static volatile String lastRid = "";
private static volatile String lastTitle = "";
private static Context appCtx() {
try {
Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
java.lang.reflect.Field f = c.getDeclaredField("appContext");
f.setAccessible(true);
return (Context) f.get(null);
} catch (Throwable t) { return null; }
}
static long offsetMs(String rid) {
try {
Context c = appCtx();
if (c == null || rid == null || rid.isEmpty()) return 0;
return c.getSharedPreferences("kllyroff", 0).getLong("off_" + rid, 0L);
} catch (Throwable t) { return 0; }
}
static void saveOffsetMs(String rid, long ms) {
try {
Context c = appCtx();
if (c == null || rid == null || rid.isEmpty()) return;
if (ms > 5000) ms = 5000;
if (ms < -5000) ms = -5000;
c.getSharedPreferences("kllyroff", 0).edit().putLong("off_" + rid, ms).commit();
} catch (Throwable ignored) {}
}
private static List<Line> applyOffset(List<Line> lines, String rid) {
long off = offsetMs(rid);
if (off == 0 || lines == null) return lines;
List<Line> out = new ArrayList<Line>();
for (Line l : lines) out.add(new Line(Math.max(0, l.timeMs + off), l.text));
log("lyrics2 offset applied rid=" + rid + " offMs=" + off);
return out;
}

// ---------- lyrics cache (3.0.80) ----------
// Reopening the lyrics page used to rerun the whole multi-source
// network chain every time. Cache validated lines in memory (50
// songs) + filesDir so reopening / restarting shows instantly and
// works offline. Key binds rid+title+artist+duration so a reused
// rid can never serve another song's lyrics. Only consensus-
// validated results are stored; empty results are never cached.
private static final java.util.LinkedHashMap<String, List<Line>> MEM_CACHE =
new java.util.LinkedHashMap<String, List<Line>>(16, 0.75f, true) {
protected boolean removeEldestEntry(java.util.Map.Entry<String, List<Line>> e) {
return size() > 50;
}
};
private static String cacheKey(String rid, String title, String artist, int dur) {
String raw = (rid == null ? "" : rid.trim()) + "|" + normTitle(title)
+ "|" + normArtist(artist) + "|" + dur;
try {
byte[] h = java.security.MessageDigest.getInstance("SHA-256")
.digest(raw.getBytes("UTF-8"));
StringBuilder b = new StringBuilder();
for (byte x : h) b.append(String.format("%02x", x & 0xff));
return b.toString();
} catch (Throwable t) { return Integer.toHexString(raw.hashCode()); }
}
private static java.io.File cacheFile(String key) {
try {
Context c = appCtx();
if (c == null) return null;
java.io.File dir = new java.io.File(c.getFilesDir(), "kllyrics-cache");
if (!dir.exists()) dir.mkdirs();
return new java.io.File(dir, key + ".txt");
} catch (Throwable t) { return null; }
}
private static List<Line> cacheGet(String rid, String title, String artist, int dur) {
String key = cacheKey(rid, title, artist, dur);
synchronized (MEM_CACHE) {
List<Line> hit = MEM_CACHE.get(key);
if (hit != null && !hit.isEmpty()) { log("lyrics2 cache mem-hit"); return hit; }
}
try {
java.io.File f = cacheFile(key);
if (f == null || !f.isFile() || f.length() == 0 || f.length() > 512 * 1024) return null;
List<Line> lines = new ArrayList<Line>();
java.io.BufferedReader r = new java.io.BufferedReader(
new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
try {
String row;
while ((row = r.readLine()) != null) {
int tab = row.indexOf('\t');
if (tab <= 0) continue;
long t = Long.parseLong(row.substring(0, tab));
String text = row.substring(tab + 1);
if (!text.trim().isEmpty()) lines.add(new Line(t, text));
}
} finally { r.close(); }
if (contentReason(lines, dur, title) != null) { f.delete(); return null; }
synchronized (MEM_CACHE) { MEM_CACHE.put(key, lines); }
log("lyrics2 cache disk-hit lines=" + lines.size());
return lines;
} catch (Throwable t) { return null; }
}
private static void cachePut(String rid, String title, String artist, int dur, List<Line> lines) {
if (lines == null || lines.isEmpty()) return;
String key = cacheKey(rid, title, artist, dur);
synchronized (MEM_CACHE) { MEM_CACHE.put(key, lines); }
try {
java.io.File f = cacheFile(key);
if (f == null) return;
java.io.File tmp = new java.io.File(f.getParentFile(), key + ".tmp");
java.io.BufferedWriter w = new java.io.BufferedWriter(
new java.io.OutputStreamWriter(new java.io.FileOutputStream(tmp), "UTF-8"));
try {
for (Line l : lines) {
w.write(Long.toString(l.timeMs)); w.write('\t');
w.write(l.text.replace('\n', ' ').replace('\r', ' ')); w.newLine();
}
} finally { w.close(); }
if (f.exists()) f.delete();
tmp.renameTo(f);
log("lyrics2 cache stored lines=" + lines.size());
} catch (Throwable ignored) {}
}
/** COUI dialog entry (2.9.139): offset controls live inside the
 * lyrics-settings COUI dialog; native AlertDialog retired. */
public static long currentOffsetMs() { return offsetMs(lastRid); }
public static String currentRid() { return lastRid == null ? "" : lastRid; }
private static volatile String reloadRid = "";
private static volatile int reloadCount = 0;
private static volatile long reloadFirstMs = 0L;
public static boolean hasOffsetSong() { return lastRid != null && !lastRid.isEmpty(); }
public static long adjustOffsetMs(long delta) {
if (!hasOffsetSong()) return 0;
saveOffsetMs(lastRid, offsetMs(lastRid) + delta);
return offsetMs(lastRid);
}
public static long resetOffsetMs() {
if (!hasOffsetSong()) return 0;
saveOffsetMs(lastRid, 0);
return 0;
}
public static void showOffsetDialog(final Context ctx) {
try {
Toast.makeText(ctx, "歌词偏移在歌词页右上角三点菜单里调", Toast.LENGTH_LONG).show();
} catch (Throwable ignored) {}
}

// ---------- cross-source timeline voting (2.9.133) ----------
static final class Scored {
Cand cand; List<Line> lines; long firstMs; long lastMs; int rank;
Scored(Cand c, List<Line> l, int r) {
cand = c; lines = l; rank = r;
firstMs = firstRealMs(l);
lastMs = l.isEmpty() ? 0 : l.get(l.size() - 1).timeMs;
}
}
private static boolean isCredit(String x) {
if (x.contains("作词") || x.contains("作曲") || x.contains("编曲")
|| x.contains("制作人") || x.contains("出品") || x.contains("发行")
|| x.contains("演唱") || x.contains("混音") || x.contains("母带"))
return true;
int colon = x.indexOf('：');
if (colon < 0) colon = x.indexOf(':');
if (colon > 0 && colon <= 6) return true;
// title line "song - artist" at 0s is not the vocal onset;
// counting it made correct timelines look like excerpts.
if (x.contains(" - ") && x.length() <= 40) return true;
return false;
}
static long firstRealMs(List<Line> lines) {
for (Line l : lines) if (!isCredit(l.text)) return l.timeMs;
return lines.isEmpty() ? 0 : lines.get(0).timeMs;
}
private static long medianLong(List<Long> v) {
Collections.sort(v);
return v.get(v.size() / 2);
}
/** Pick candidate whose timeline agrees with the majority.
 * 3.0.3 item 29: identical lyric text from multiple sources
 * counts ONCE (same upstream re-served was voting for
 * itself), line-text overlap with the rest of the pool is
 * scored (timeline-only voting could pick wrong-song lyrics
 * with a similar timeline), and unknown/known duration diff
 * feeds the penalty. User loosening kept: nothing here
 * rejects, it only ranks. */
private static String textKey(List<Line> lines) {
StringBuilder b = new StringBuilder();
for (Line l : lines) b.append(normTitle(l.text)).append('\n');
long f = lines.isEmpty() ? 0 : firstRealMs(lines);
long l = lines.isEmpty() ? 0 : lines.get(lines.size() - 1).timeMs;
return Integer.toHexString(b.toString().hashCode()) + ":" + lines.size()
+ ":" + (f / 5000) + ":" + (l / 10000);
}
private static java.util.Set<String> lineSet(List<Line> lines) {
java.util.Set<String> out = new java.util.HashSet<String>();
for (Line l : lines) {
String n = normTitle(l.text);
if (!n.isEmpty() && !isCredit(l.text)) out.add(n);
}
return out;
}
static Scored pickConsensus(List<Scored> pool) {
if (pool.isEmpty()) return null;
// Dedupe identical text: keep the best-ranked copy only.
java.util.Map<String, Scored> byText =
        new java.util.LinkedHashMap<String, Scored>();
for (Scored sc : pool) {
String k = textKey(sc.lines);
Scored prev = byText.get(k);
if (prev == null || sc.rank < prev.rank) byText.put(k, sc);
}
pool = new ArrayList<Scored>(byText.values());
if (pool.size() == 1) return pool.get(0);
// hard coverage gate: excerpt timeline loses outright when a
// full-coverage candidate exists in the pool.
long mxLast = 0;
for (Scored sc : pool) if (sc.lastMs > mxLast) mxLast = sc.lastMs;
if (mxLast > 120000) {
List<Scored> full = new ArrayList<Scored>();
for (Scored sc : pool) if (sc.lastMs * 5 >= mxLast * 3) full.add(sc);
if (!full.isEmpty() && full.size() < pool.size()) {
log("lyrics2 coverage-gate drop=" + (pool.size() - full.size()));
pool = full;
if (pool.size() == 1) return pool.get(0);
}
}
List<Long> firsts = new ArrayList<Long>();
List<Long> counts = new ArrayList<Long>();
List<Long> lasts = new ArrayList<Long>();
List<java.util.Set<String>> sets = new ArrayList<java.util.Set<String>>();
for (Scored sc : pool) {
firsts.add(sc.firstMs); counts.add((long) sc.lines.size()); lasts.add(sc.lastMs);
sets.add(lineSet(sc.lines));
}
long mf = medianLong(firsts), mc = medianLong(counts), ml = medianLong(lasts);
long maxLast = 0, maxCount = 0;
for (Scored sc : pool) {
if (sc.lastMs > maxLast) maxLast = sc.lastMs;
if (sc.lines.size() > maxCount) maxCount = sc.lines.size();
}
Scored best = null; long bestPenalty = Long.MAX_VALUE;
for (int i = 0; i < pool.size(); i++) {
Scored sc = pool.get(i);
long penalty = 0;
long df = Math.abs(sc.firstMs - mf);
if (df > 2500) penalty += 100000 + df;
else penalty += df / 10;
long dc = Math.abs(sc.lines.size() - mc);
if (mc > 0 && dc * 100 > mc * 30) penalty += 50000 + dc * 100;
else penalty += dc * 10;
long dl = Math.abs(sc.lastMs - ml);
if (dl > 5000) penalty += 20000 + dl / 10;
// Text consistency: average Jaccard overlap vs other pool
// members; a wrong-song candidate overlaps near zero.
if (pool.size() > 2 && !sets.get(i).isEmpty()) {
double sum = 0; int n = 0;
for (int j = 0; j < pool.size(); j++) {
if (j == i || sets.get(j).isEmpty()) continue;
int inter = 0;
for (String x : sets.get(i)) if (sets.get(j).contains(x)) inter++;
int union = sets.get(i).size() + sets.get(j).size() - inter;
if (union > 0) { sum += (double) inter / union; n++; }
}
if (n > 0) penalty += (long) ((1.0 - sum / n) * 30000);
}
// Duration: unknown demoted, known diff is a secondary term.
if (sc.cand.diff < 0) penalty += 20000;
else if (sc.cand.diff != 9999) penalty += sc.cand.diff * 100L;
// 3.0.31 excerpt coverage: a 43s clip timeline must never
// outvote a full-song timeline in the same pool.
if (maxLast > 120000 && sc.lastMs * 5 < maxLast * 3) penalty += 200000;
if (maxCount >= 20 && sc.lines.size() * 2 < maxCount) penalty += 100000;
penalty += sc.rank * 100;
log("lyrics2 vote " + sc.cand.source + " first=" + sc.firstMs / 1000
+ "s lines=" + sc.lines.size() + " last=" + sc.lastMs / 1000
+ "s penalty=" + penalty);
if (penalty < bestPenalty) { bestPenalty = penalty; best = sc; }
}
log("lyrics2 vote median first=" + mf / 1000 + "s lines=" + mc
+ " last=" + ml / 1000 + "s picked=" + best.cand.source);
return best;
}

// ---------- sources ----------
/** Kuwo exact-rid lyrics. Returns validated lines or null. */
private static List<Line> kuwoRid(String rid, String sTitle, String sArtist, int sDur, int gen) {
if (rid == null || rid.trim().isEmpty()) return null;
String body = httpGet(
"https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + enc(rid.trim()), 4000, gen);
if (body == null) { log("lyrics2 kuwo-rid no-response rid=" + rid); return null;}
try {
JSONObject root = new JSONObject(body.trim());
JSONObject data = root.optJSONObject("data");
if (data == null) {
log("lyrics2 kuwo-rid empty rid=" + rid + " msg=" + root.optString("msg"));
return null;
}
JSONObject info = data.optJSONObject("songinfo");
// Soft-fix B: rid identity alone is not alignment when the
// response carries no songinfo to verify against; previously
// missing info silently passed both title/artist checks.
if (info == null) {
log("lyrics2 kuwo-rid reject-no-songinfo rid=" + rid);
return null;
}
if (info!= null) {
String t = info.optString("name");
if (t.isEmpty()) t = info.optString("songName");
String a = info.optString("artist");
if (!t.isEmpty() &&!titleAligned(sTitle, t)) {
log("lyrics2 kuwo-rid reject-title info=" + t);
return null;
}
if (!a.isEmpty() &&!artistExact(sArtist, a)) {
log("lyrics2 kuwo-rid reject-artist info=" + a);
return null;
}
}
JSONArray arr = data.optJSONArray("lrclist");
if (arr == null || arr.length() == 0) {
log("lyrics2 kuwo-rid no-lrclist rid=" + rid);
return null;
}
List<Line> lines = new ArrayList<Line>();
for (int i = 0; i < arr.length(); i++) {
JSONObject o = arr.optJSONObject(i);
if (o == null) continue;
String text = o.optString("lineLyric");
if (text.isEmpty()) text = o.optString("lyric");
if (text.trim().isEmpty()) continue;
double sec = 0;
try { sec = Double.parseDouble(o.optString("time"));} catch (Throwable ignored) {}
lines.add(new Line((long) (sec * 1000), text.trim()));
}
Collections.sort(lines, new Comparator<Line>() {
public int compare(Line a, Line b) {
return a.timeMs < b.timeMs? -1: (a.timeMs == b.timeMs? 0: 1);
}
});
String reason = contentReason(lines, sDur, sTitle);
if (reason!= null) {
log("lyrics2 kuwo-rid " + reason);
return null;
}
log("lyrics2 kuwo-rid picked lines=" + lines.size());
return lines;
} catch (Throwable t) {
log("lyrics2 kuwo-rid exc " + t.getClass().getSimpleName());
return null;
}
}

private static void collectNetease(String query, List<Cand> out, Set<String> seen, int gen) {
if (stale(gen)) return;
try {
Class<?> cls = Class.forName("com.klmusic.app.data.NeteaseApi");
Object inst = cls.getField("INSTANCE").get(null);
Object r = call(inst, "search", new Class<?>[]{String.class, int.class}, query, 20);
if (!(r instanceof List)) return;
for (Object m: (List<?>) r) {
String id = str(m, "getId");
Cand c = new Cand("netease", str(m, "getTitle"), str(m, "getArtist"),
(int) (lng(m, "getDurationMs") / 1000), id, "");
if (seen.add(c.key())) out.add(c);
}
} catch (Throwable t) {
log("lyrics2 netease search exc " + t.getClass().getSimpleName());
}
}

private static void collectKugou(String query, List<Cand> out, Set<String> seen, int gen) {
String body = httpGet("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword="
+ enc(query), 6000, gen);
if (body == null) { log("lyrics2 kugou search no-response"); return;}
try {
JSONArray arr = new JSONObject(body).optJSONArray("candidates");
if (arr == null) return;
for (int i = 0; i < arr.length(); i++) {
JSONObject o = arr.optJSONObject(i);
if (o == null) continue;
long d = o.optLong("duration");
int durSec = d > 10000? (int) (d / 1000): (int) d;
Cand c = new Cand("kugou", o.optString("song"), o.optString("singer"),
durSec, o.optString("id"), o.optString("accesskey"));
if (seen.add(c.key())) out.add(c);
}
} catch (Throwable t) {
log("lyrics2 kugou search exc " + t.getClass().getSimpleName());
}
}

/** Kugou hash route (2.9.140): keyword lyrics search often
 *  returns only variant durations (e.g. 心似烟火/苏星婕 177s
 *  original, keyword candidates 30/120/147s all reject-duration)
 *  while hash search returns the exact 177s candidate. Find the
 *  exact song via Kugou song search, then lyrics by hash. */
private static void collectKugouHash(String title, String artist, int dur,
        List<Cand> out, Set<String> seen, int gen) {
try {
String body = httpGet("http://mobilecdn.kugou.com/api/v3/search/song"
+ "?format=json&page=1&pagesize=20&showtype=1&keyword="
+ enc((title + " " + artist).trim()), 6000, gen);
if (body == null) return;
JSONArray info = new JSONObject(body).optJSONObject("data") == null
? null : new JSONObject(body).optJSONObject("data").optJSONArray("info");
if (info == null) return;
for (int i = 0; i < info.length(); i++) {
JSONObject o = info.optJSONObject(i);
if (o == null) continue;
String t = o.optString("songname");
String a = o.optString("singername");
int d = o.optInt("duration");
String hash = o.optString("hash");
if (hash.isEmpty() || !titleAligned(title, t) || !artistExact(artist, a)) continue;
if (dur > 0 && d > 0 && Math.abs(dur - d) > 5) continue;
String lb = httpGet("https://lyrics.kugou.com/search?ver=1&man=yes"
+ "&client=pc&keyword=" + enc((title + " " + artist).trim())
+ "&hash=" + enc(hash), 6000, gen);
if (lb == null) continue;
JSONArray arr = new JSONObject(lb).optJSONArray("candidates");
if (arr == null) continue;
for (int j = 0; j < arr.length(); j++) {
JSONObject c = arr.optJSONObject(j);
if (c == null) continue;
long dd = c.optLong("duration");
int durSec = dd > 10000 ? (int) (dd / 1000) : (int) dd;
Cand cand = new Cand("kugou", c.optString("song"), c.optString("singer"),
durSec, c.optString("id"), c.optString("accesskey"));
if (seen.add(cand.key())) out.add(cand);
}
log("lyrics2 kugou-hash added hash=" + hash.substring(0, Math.min(8, hash.length())));
return;
}
} catch (Throwable t) {
log("lyrics2 kugou-hash exc " + t.getClass().getSimpleName());
}
}

private static String fetchLrc(Cand c, int gen) {
if (stale(gen)) return null;
try {
if ("netease".equals(c.source)) {
Class<?> cls = Class.forName("com.klmusic.app.data.NeteaseApi");
Object inst = cls.getField("INSTANCE").get(null);
Object r = call(inst, "lyric", new Class<?>[]{String.class}, c.id);
return r == null? null: r.toString();
}
if (c.id.isEmpty() || c.accesskey.isEmpty()) return null;
String body = httpGet("https://lyrics.kugou.com/download?ver=1&client=pc&id="
+ enc(c.id) + "&accesskey=" + enc(c.accesskey)
+ "&fmt=lrc&charset=utf8", 6000, gen);
if (body == null) return null;
String content = new JSONObject(body).optString("content");
if (content.isEmpty()) return null;
return new String(Base64.getDecoder().decode(content), "UTF-8");
} catch (Throwable t) {
log("lyrics2 fetch exc " + c.source + " " + t.getClass().getSimpleName());
return null;
}
}

/** Entry: song is com.klmusic.app.data.Song. Returns List<LyricLine>. */
public static List<Object> load(Object song) {
List<Object> empty = new ArrayList<Object>();
// Cache first: reopening the page must not rerun the network
// chain, and cached lyrics stay available offline / unauthed.
try {
String ct = str(song, "getTitle"), ca = str(song, "getArtist");
String cr = str(song, "getRid");
int cd = (int) lng(song, "getDurationSec");
List<Line> hit = cacheGet(cr, ct, ca, cd);
if (hit != null) {
GEN.incrementAndGet();
HttpURLConnection prev0 = activeConn;
if (prev0 != null) try { prev0.disconnect(); } catch (Throwable ignored) {}
lastRid = cr; lastTitle = ct;
return toLyricLines(applyOffset(hit, cr));
}
} catch (Throwable ignored) {}
// 3.0.13: no source authorization -> no online lyrics fetch.
if (!authGate("gateLyrics")) return empty;
int gen = GEN.incrementAndGet();
deadlineMs = System.currentTimeMillis() + 25000L;
// Wake the superseded load out of its blocking read at once.
HttpURLConnection prev = activeConn;
if (prev != null) try { prev.disconnect(); } catch (Throwable ignored) {}
try {
String title = str(song, "getTitle");
String artist = str(song, "getArtist");
String rid = str(song, "getRid");
int dur = (int) lng(song, "getDurationSec");
lastRid = rid; lastTitle = title;
// 2.9.140: third reload of same song within 30s delays 0.5s
long nowMs = System.currentTimeMillis();
if (rid.equals(reloadRid) && nowMs - reloadFirstMs < 30000L) {
reloadCount++;
} else { reloadRid = rid; reloadCount = 1; reloadFirstMs = nowMs; }
if (reloadCount >= 3) {
log("lyrics2 reload #" + reloadCount + " delay 500ms rid=" + rid);
try { Thread.sleep(500L); } catch (InterruptedException ignored) {}
}
log("lyrics2 song rid=" + rid + " [" + title + "/" + artist + "/" + dur + "s]");

// 1) exact rid source: keep as a voting candidate instead of
// returning at once, so a mis-timed Kuwo file can be outvoted.
List<Scored> pool = new ArrayList<Scored>();
List<Line> kuwo = kuwoRid(rid, title, artist, dur, gen);
if (kuwo != null) {
pool.add(new Scored(new Cand("kuwo-rid", title, artist, dur, rid, ""), kuwo, 0));
}

// 2) cross-source candidates, niche second pass title-only
List<Cand> all = new ArrayList<Cand>();
Set<String> seen = new HashSet<String>();
String q1 = (title + " " + artist).trim();
collectNetease(q1, all, seen, gen);
collectKugou(q1, all, seen, gen);
collectKugouHash(title, artist, dur, all, seen, gen);
if (stale(gen)) { log("lyrics2 superseded"); return empty; }
List<Cand> strict = strictOnly(all, title, artist, dur);
if (strict.isEmpty()) {
int before = all.size();
collectNetease(title, all, seen, gen);
collectKugou(title, all, seen, gen);
if (stale(gen)) { log("lyrics2 superseded"); return empty; }
if (all.size() > before) {
log("lyrics2 title-only retry added=" + (all.size() - before));
strict = strictOnly(all, title, artist, dur);
}
}
if (strict.isEmpty()) {
String core = coreTitleRaw(title);
if (!core.isEmpty() && !core.equals(title)) {
int before2 = all.size();
collectNetease((core + " " + artist).trim(), all, seen, gen);
collectKugou((core + " " + artist).trim(), all, seen, gen);
collectNetease(core, all, seen, gen);
collectKugou(core, all, seen, gen);
if (stale(gen)) { log("lyrics2 superseded"); return empty; }
log("lyrics2 core-title retry core=" + core + " added=" + (all.size() - before2));
strict = strictOnly(all, title, artist, dur);
}
}
logCandidates(all);
if (strict.isEmpty()) {
// Duration-metadata rescue (3.0.2 item 17): same gate as strict
// candidates -- title/artist/variant (both sides) all checked --
// with ONLY the duration-metadata verdict waived, and only when
// the lyric content timeline itself fits the song duration.
// Candidates are tried smallest duration-diff first and the
// result goes through pickConsensus voting with any kuwo-rid
// candidate instead of returning the first fetched.
List<Cand> rescue = new ArrayList<Cand>();
for (Cand c : all) {
String r = gateReason(title, artist, dur, c);
if (r == null || r.startsWith("reject-duration")) rescue.add(c);
}
Collections.sort(rescue, new Comparator<Cand>() {
public int compare(Cand a, Cand b) { return a.diff - b.diff; }
});
int rescueTries = 0;
for (Cand c : rescue) {
if (rescueTries >= 3) break;
if (stale(gen)) break;
rescueTries++;
String lrc = fetchLrc(c, gen);
if (lrc == null || lrc.trim().isEmpty()) continue;
if (lrcExcerpt(lrc, title)) { log("lyrics2 excerpt-ti " + c.describe()); continue; }
List<Line> lines = parseLrc(lrc);
if (contentReason(lines, Math.max(dur, c.durSec), title) == null) {
log("lyrics2 duration-rescue " + c.describe());
pool.add(new Scored(c, lines, 9));
}
}
if (!pool.isEmpty()) {
Scored best = pickConsensus(pool);
log("lyrics2 done rescue/kuwo-rid " + best.cand.source
+ " lines=" + best.lines.size() + " pool=" + pool.size());
cachePut(rid, title, artist, dur, best.lines);
return toLyricLines(applyOffset(best.lines, rid));
}
log("lyrics2 done empty no-strict-candidate total=" + all.size());
return empty;
}

// 3) unified ranking: known duration, smallest diff, netease tie-break
Collections.sort(strict, new Comparator<Cand>() {
public int compare(Cand a, Cand b) {
if (a.diff!= b.diff) return a.diff - b.diff;
if (a.durSec != b.durSec) return b.durSec - a.durSec;
int pa = "netease".equals(a.source)? 0: 1;
int pb = "netease".equals(b.source)? 0: 1;
return pa - pb;
}
});

// 3.0.31: song metadata duration can itself be the excerpt
// length (43s) while playback resolves the full song; strict
// then holds only clips. Append longest duration-rejects so
// voting/coverage can pick the full timeline.
int maxStrictDur = 0;
for (Cand c : strict) if (c.durSec > maxStrictDur) maxStrictDur = c.durSec;
if (maxStrictDur > 0 && maxStrictDur < 90) {
List<Cand> longer = new ArrayList<Cand>();
for (Cand c : all) {
String r = gateReason(title, artist, dur, c);
if (r != null && r.startsWith("reject-duration") && c.durSec > 120)
longer.add(c);
}
Collections.sort(longer, new Comparator<Cand>() {
public int compare(Cand a, Cand b) { return b.durSec - a.durSec; }
});
for (int i = Math.min(3, longer.size()) - 1; i >= 0; i--) {
strict.add(0, longer.get(i));
log("lyrics2 excerpt-guard add " + longer.get(i).describe());
}
}
// 4) fetch up to 5 strict candidates, content-validate ALL,
// then timeline-vote instead of first-pass wins (2.9.133).
int tries = Math.min(8, strict.size());
for (int i = 0; i < tries; i++) {
if (stale(gen)) { log("lyrics2 superseded"); return empty; }
Cand c = strict.get(i);
String lrc = fetchLrc(c, gen);
if (lrc == null || lrc.trim().isEmpty()) {
log("lyrics2 try " + c.describe() + " fetch-empty");
continue;
}
if (lrcExcerpt(lrc, title)) {
log("lyrics2 try " + c.describe() + " excerpt-ti");
continue;
}
List<Line> lines = parseLrc(lrc);
String reason = contentReason(lines, Math.max(dur, c.durSec), title);
if (reason!= null) {
log("lyrics2 try " + c.describe() + " " + reason);
continue;
}
pool.add(new Scored(c, lines, i + 1));
}
if (!pool.isEmpty()) {
Scored best = pickConsensus(pool);
log("lyrics2 done " + best.cand.source + " [" + best.cand.title + "/"
+ best.cand.artist + "/" + best.cand.durSec + "s] lines="
+ best.lines.size() + " pool=" + pool.size());
cachePut(rid, title, artist, dur, best.lines);
return toLyricLines(applyOffset(best.lines, rid));
}
log("lyrics2 done empty strict=" + strict.size() + " all-content-rejected");
return empty;
} catch (Throwable t) {
log("lyrics2 exc " + t.getClass().getName() + ": " + t.getMessage());
return empty;
}
}

private static List<Cand> strictOnly(List<Cand> all, String title, String artist, int dur) {
List<Cand> out = new ArrayList<Cand>();
for (Cand c: all) {
String r = gateReason(title, artist, dur, c);
c.gate = r == null? "strict-pass": r;
if (r == null) out.add(c);
}
return out;
}
private static void logCandidates(List<Cand> all) {
int n = 0, p = 0;
for (Cand c: all) if ("strict-pass".equals(c.gate)) p++;
log("lyrics2 candidates total=" + all.size() + " strict=" + p);
for (Cand c: all) {
if (n >= 8) break;
log("lyrics2 cand " + c.describe());
n++;
}
}
}
