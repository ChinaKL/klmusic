package com.klmusic.app.data;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;
/** QQ / Migu / Bilibili fallback sources (the ones KLMusic did not
* have; existing Kuwo/Kugou/Netease/Qishui/YouTube untouched).
* Interface reference: MusicFree plugin ecosystem from the user's
* JS-source list -- Z-series qq.js/bl.js (martin65536/z-music-plugins,
* deobfuscated from wenshao/xmly) and Domdkw/MusicFree-migu.
* Those plugins route QQ/Bili through a third-party gateway
* (ws.suol.cc, tested dead 2026-12-22) and Migu through official
* domains, so this is a self-written client-direct implementation
* against the official APIs instead of running plugin JS:
* phone (CN IP) -> y.qq.com / migu.cn / bilibili.com.
* Only used after the existing sources have no complete original.
* Strict: exact core title + artist match, variant (live/cover/DJ/
* remix/karaoke...) rejected, duration checked; the caller still
* probes the audio and discards previews. VIP tracks with no
* anonymous full URL simply return null. */
public class kljs {
static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36";
// Variant judgement is shared with klresolve/kllyrics
// (klresolve.variantText / albumVariant): one narrow
// table everywhere. The old local table additionally
// blocked bare 车载 in titles (抖音/氛围/钢琴/纯音乐/
// 清唱/变速 were already in the shared list), mis-killing
// originals carrying 车载 as a tag/compilation name; only
// strong markers reject now, same as the album gate.
static String enc(String s){ try{return URLEncoder.encode(s==null?"":s,"UTF-8");}catch(Exception e){return "";}}
static String norm(String s){
if (s == null) return "";
return s.replaceAll("<[^>]+>", "")
.replaceAll("[\\s()\\[\\]（）·\\-_.,!！，。、'\"~～:：;；/|《》「」『』&]", "")
.toLowerCase(Locale.ROOT);
}
static boolean variantBlocked(String cand, String title){
return klresolve.variantText(cand)
&&!klresolve.variantText(title);
}
static boolean artistHit(String candArtist, String artist){
String a = norm(candArtist), w = norm(artist);
if (w.isEmpty()) return true;
if (a.contains(w) || w.contains(a)) return true;
// multi-artist: any token of the wanted artist present
for (String t: artist.split("[/、,&]")) {
String nt = norm(t);
if (nt.length() >= 2 && a.contains(nt)) return true;
}
return false;
}
static String readAll(HttpURLConnection c) throws Exception {
InputStream in = c.getInputStream();
ByteArrayOutputStream o = new ByteArrayOutputStream();
byte[] b = new byte[8192]; int n;
while ((n = in.read(b)) > 0) o.write(b, 0, n);
in.close(); c.disconnect();
return o.toString("UTF-8");
}
static JSONObject getJson(String url, String referer, String cookie) throws Exception {
HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
c.setConnectTimeout(8000); c.setReadTimeout(15000);
c.setRequestProperty("User-Agent", UA);
if (referer!= null) c.setRequestProperty("Referer", referer);
if (cookie!= null) c.setRequestProperty("Cookie", cookie);
if (c.getResponseCode()!= 200) { c.disconnect(); return null;}
return new JSONObject(readAll(c));
}
static JSONObject postJson(String url, JSONObject body, String referer) throws Exception {
HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
c.setConnectTimeout(8000); c.setReadTimeout(15000);
c.setRequestMethod("POST"); c.setDoOutput(true);
c.setRequestProperty("User-Agent", UA);
c.setRequestProperty("Content-Type", "application/json");
if (referer!= null) c.setRequestProperty("Referer", referer);
byte[] data = body.toString().getBytes("UTF-8");
OutputStream out = c.getOutputStream(); out.write(data); out.close();
if (c.getResponseCode()!= 200) { c.disconnect(); return null;}
return new JSONObject(readAll(c));
}

/* ---------------- QQ Music (official musicu) ---------------- */
public static String qq(String title, String artist, int dur){
try {
JSONObject param = new JSONObject()
.put("num_per_page", 20).put("page_num", 1)
.put("query", title + " " + artist).put("search_type", 0);
JSONObject body = new JSONObject()
.put("comm", new JSONObject().put("ct", 24).put("cv", 0))
.put("req", new JSONObject().put("method", "DoSearchForQQMusicDesktop")
.put("module", "music.search.SearchCgiService").put("param", param));
JSONObject d = postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", body, "https://y.qq.com/");
if (d == null) return null;
JSONArray list = d.getJSONObject("req").getJSONObject("data")
.getJSONObject("body").getJSONObject("song").optJSONArray("list");
if (list == null) return null;
for (int i = 0; i < list.length(); i++) {
JSONObject it = list.optJSONObject(i); if (it == null) continue;
String name = it.optString("name", it.optString("title"));
if (!norm(name).equals(norm(title))) continue;
StringBuilder singers = new StringBuilder();
JSONArray sg = it.optJSONArray("singer");
if (sg!= null) for (int j = 0; j < sg.length(); j++)
singers.append(sg.optJSONObject(j) == null? "": sg.optJSONObject(j).optString("name")).append("/");
// Variant marker may hide in singer/album, title plain.
String album = it.optJSONObject("album") == null? ""
: it.optJSONObject("album").optString("name");
if ((variantBlocked(name + "/" + singers, title)
|| (klresolve.albumVariant(album)&&!klresolve.variantText(title)))
&&!variantBlocked(artist, title)) continue;
if (!artistHit(singers.toString(), artist)) continue;
int cd = it.optInt("interval");
if (dur > 0 && cd > 0 && Math.abs(cd - dur) > 5) continue;
String mid = it.optString("mid");
String media = it.optJSONObject("file") == null? mid
: it.optJSONObject("file").optString("media_mid", mid);
if (mid.isEmpty()) continue;
String url = qqVkey(mid, media.isEmpty()? mid: media);
if (url!= null) return url;
}
} catch (Exception ignored) {}
return null;
}
static String qqVkey(String mid, String media){
try {
int qq = klresolve.effQ("qq", klresolve.globalQ());
String[] files = qq >= 2 ? new String[]{"M800" + media + ".mp3", "M500" + media + ".mp3", "C400" + media + ".m4a"}
  : qq == 1 ? new String[]{"M500" + media + ".mp3", "C400" + media + ".m4a"}
  : new String[]{"C400" + media + ".m4a", "M500" + media + ".mp3"};
JSONArray fn = new JSONArray(); for (String f: files) fn.put(f);
JSONObject param = new JSONObject()
.put("guid", "1234567890").put("songmid", new JSONArray().put(mid))
.put("songtype", new JSONArray().put(0)).put("uin", "0")
.put("loginflag", 1).put("platform", "20").put("filename", fn);
JSONObject body = new JSONObject()
.put("comm", new JSONObject().put("ct", 24).put("cv", 0).put("uin", 0))
.put("req_1", new JSONObject().put("method", "CgiGetVkey")
.put("module", "vkey.GetVkeyServer").put("param", param));
JSONObject d = postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", body, "https://y.qq.com/");
if (d == null) return null;
JSONObject data = d.getJSONObject("req_1").getJSONObject("data");
JSONArray sip = data.optJSONArray("sip");
String host = (sip!= null && sip.length() > 0)? sip.optString(0): "https://isure.stream.qqmusic.qq.com/";
JSONArray infos = data.optJSONArray("midurlinfo");
if (infos == null) return null;
for (int i = 0; i < infos.length(); i++) {
String purl = infos.optJSONObject(i) == null? "": infos.optJSONObject(i).optString("purl");
if (!purl.isEmpty()) return purl.startsWith("http")? purl: host + purl;
}
} catch (Exception ignored) {}
return null;
}

/* ---------------- Migu (official app.c.nf / app.c.vip) ---------------- */
public static String migu(String title, String artist, int dur){
try {
JSONObject d = getJson("https://app.c.nf.migu.cn/bmw/search/song/v1.0?text="
+ enc(title + " " + artist) + "&pageNo=1&pageSize=20",
"https://music.migu.cn/", null);
if (d == null) return null;
JSONArray items = d.getJSONObject("data").optJSONArray("items");
if (items == null) return null;
for (int i = 0; i < items.length(); i++) {
JSONObject it = items.optJSONObject(i); if (it == null) continue;
JSONObject s = it.optJSONObject("song"); if (s == null) s = it;
String name = s.optString("songName");
if (!norm(name).equals(norm(title))) continue;
StringBuilder singers = new StringBuilder();
JSONArray sg = s.optJSONArray("singerList");
if (sg!= null) for (int j = 0; j < sg.length(); j++)
singers.append(sg.optJSONObject(j) == null? "": sg.optJSONObject(j).optString("name")).append("/");
String album = s.optString("albumName", s.optString("album"));
if ((variantBlocked(name + "/" + singers, title)
|| (klresolve.albumVariant(album)&&!klresolve.variantText(title)))
&&!variantBlocked(artist, title)) continue;
if (!artistHit(singers.toString(), artist)) continue;
int cd = s.optInt("duration");
if (dur > 0 && cd > 0 && Math.abs(cd - dur) > 5) continue;
String cid = s.optString("contentId"), cp = s.optString("copyrightId");
if (cid.isEmpty()) continue;
for (String tone: klresolve.effQ("migu", klresolve.globalQ()) >= 1 ? new String[]{"HQ", "PQ"} : new String[]{"PQ", "HQ"}) {
try {
HttpURLConnection c = (HttpURLConnection) new URL(
"https://app.c.vip.migu.cn/MIGUM3.0/strategy/pc/listen/v1.0?contentId=" + enc(cid)
+ "&copyrightId=" + enc(cp) + "&resourceType=2&toneFlag=" + tone).openConnection();
c.setConnectTimeout(8000); c.setReadTimeout(15000);
c.setRequestProperty("User-Agent", UA);
c.setRequestProperty("Channel", "014X031");
c.setRequestProperty("Referer", "https://music.migu.cn/");
if (c.getResponseCode()!= 200) { c.disconnect(); continue;}
JSONObject r = new JSONObject(readAll(c));
JSONObject data = r.optJSONObject("data");
if (data == null ||!data.optString("cannotCode").isEmpty()) continue;
String url = findUrl(data);
if (url!= null) return url;
} catch (Exception ignored) {}
}
}
} catch (Exception ignored) {}
return null;
}
static String findUrl(Object o){
if (o instanceof JSONObject) {
JSONObject j = (JSONObject) o;
for (String k: new String[]{"url", "listenUrl", "playUrl", "audioUrl"}) {
String v = j.optString(k);
if (v.startsWith("http")) return v;
}
Iterator<String> keys = j.keys();
while (keys.hasNext()) {
String v = findUrl(j.opt(keys.next()));
if (v!= null) return v;
}
} else if (o instanceof JSONArray) {
JSONArray a = (JSONArray) o;
for (int i = 0; i < a.length(); i++) {
String v = findUrl(a.opt(i));
if (v!= null) return v;
}
}
return null;
}

/* ---------------- Bilibili (official api, buvid cookie) ---------------- */
static volatile String buvid = null;
static String biliCookie(){
if (buvid!= null) return buvid;
try {
JSONObject d = getJson("https://api.bilibili.com/x/frontend/finger/spi",
"https://www.bilibili.com/", null);
if (d!= null) {
String b3 = d.getJSONObject("data").optString("b_3");
if (!b3.isEmpty()) { buvid = "buvid3=" + b3; return buvid;}
}
} catch (Exception ignored) {}
return null;
}
static int parseDur(String t){
try {
String[] p = t.trim().split(":");
int s = 0; for (String x: p) s = s * 60 + Integer.parseInt(x);
return s;
} catch (Exception e) { return 0;}
}
public static String bili(String title, String artist, int dur){
try {
String cookie = biliCookie();
JSONObject d = getJson("https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword="
+ enc(title + " " + artist), "https://www.bilibili.com/", cookie);
if (d == null || d.optInt("code")!= 0) return null;
JSONArray res = d.getJSONObject("data").optJSONArray("result");
if (res == null) return null;
String nt = norm(title);
// score candidates: exact-ish title + artist in title/author, duration fit
List<Object[]> cand = new ArrayList<Object[]>();
for (int i = 0; i < res.length(); i++) {
JSONObject v = res.optJSONObject(i); if (v == null) continue;
String vt = v.optString("title").replaceAll("<[^>]+>", "");
String author = v.optString("author");
if (!norm(vt).contains(nt)) continue;
if (variantBlocked(vt + "/" + author, title)&&!variantBlocked(artist, title)) continue;
if (!artistHit(vt + "/" + author, artist)) continue;
int cd = parseDur(v.optString("duration"));
if (cd < 45 || cd > 900) continue;
if (dur > 0 && Math.abs(cd - dur) > 10) continue;
int score = 0;
if (norm(vt).contains(nt + norm(artist)) || norm(vt).contains(norm(artist) + nt)) score += 3;
if (dur > 0) score += Math.max(0, 5 - Math.abs(cd - dur));
cand.add(new Object[]{score, v.optString("bvid"), cd});
}
Collections.sort(cand, new Comparator<Object[]>() {
public int compare(Object[] a, Object[] b) {
return Integer.compare((Integer) b[0], (Integer) a[0]);
}
});
int tried = 0;
for (Object[] e: cand) {
if (++tried > 3) break;
String bvid = (String) e[1];
if (bvid.isEmpty()) continue;
JSONObject pages = getJson("https://api.bilibili.com/x/player/pagelist?bvid=" + enc(bvid),
"https://www.bilibili.com/", cookie);
if (pages == null || pages.optInt("code")!= 0) continue;
JSONArray pl = pages.optJSONArray("data");
if (pl == null || pl.length() == 0) continue;
long cid = pl.optJSONObject(0).optLong("cid");
int pd = pl.optJSONObject(0).optInt("duration");
if (dur > 0 && pd > 0 && Math.abs(pd - dur) > 10) continue;
JSONObject play = getJson("https://api.bilibili.com/x/player/playurl?bvid=" + enc(bvid)
+ "&cid=" + cid + "&fnval=16&fourk=1", "https://www.bilibili.com/", cookie);
if (play == null || play.optInt("code")!= 0) continue;
JSONObject dash = play.getJSONObject("data").optJSONObject("dash");
JSONArray audio = dash == null? null: dash.optJSONArray("audio");
if (audio == null) continue;
String best = null; long bestBw = -1;
int bq = klresolve.effQ("bili", klresolve.globalQ());
long cap = bq >= 2 ? Long.MAX_VALUE : (bq == 1 ? 160000L : 80000L);
for (int i = 0; i < audio.length(); i++) {
JSONObject a = audio.optJSONObject(i); if (a == null) continue;
long bw = a.optLong("bandwidth");
String u = a.optString("baseUrl", a.optString("base_url"));
if (u.startsWith("http") && bw <= cap && bw > bestBw) { bestBw = bw; best = u;}
}
if (best == null) { // all above cap: take lowest
long lowBw = Long.MAX_VALUE;
for (int i = 0; i < audio.length(); i++) {
JSONObject a = audio.optJSONObject(i); if (a == null) continue;
long bw = a.optLong("bandwidth");
String u = a.optString("baseUrl", a.optString("base_url"));
if (u.startsWith("http") && bw < lowBw) { lowBw = bw; best = u;}
}
}
if (best!= null) return best;
}
} catch (Exception ignored) {}
return null;
}
}
