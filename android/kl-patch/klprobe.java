package com.klmusic.app.data;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Audio source probe: decide full track vs preview clip from
 *  container metadata + total size, before decoding/model.
 *
 *  Root-cause fix (job3-task5): the old probe read only the
 *  first 8192 bytes with a single read() and treated every
 *  unparsable header as a preview. Full-length tracks were
 *  therefore discarded whenever the MP3 ID3 tag (cover art)
 *  exceeded 8KB, the container was OGG/Opus (no parser at
 *  all), an MP4 moov/mvhd sat at the tail, or the network
 *  returned a short first chunk. With Kuwo exact-rid as the
 *  only complete source for many songs (Netease paid tracks
 *  return an HTML page, Kugou exact hashes often have no
 *  URL, other recordings are rejected by the duration gate),
 *  that misjudgement surfaced as "song cannot play" after
 *  retries. Now: 64KB head read in a loop, OGG/Opus/WAV
 *  parsing, validated MP4 mvhd, a 64KB tail probe for OGG
 *  granule / MP4 mvhd, and -- only when duration is truly
 *  unknown -- a per-container size plausibility gate. A
 *  known short duration is still a preview and is rejected
 *  by callers; nothing here plays a known preview. */
public final class klprobe {
    private klprobe() {}

    private static final int HEAD = 65536;
    private static final ConcurrentHashMap<String, Object[]> CACHE =
            new ConcurrentHashMap<String, Object[]>();

    private static void log(String s) {
        try {
            Class.forName("com.klmusic.app.data.klplaylog")
                    .getMethod("log", String.class).invoke(null, s);
        } catch (Throwable ignored) {}
    }

    // ---------- duration estimation from head bytes ----------
    public static int actualSec(byte[] h, int n, long total) {
        try {
            if (h == null || n < 16 || total <= 0) return 0;
            // FLAC STREAMINFO exact samples
            if (h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C' && n >= 42) {
                int rate = ((h[18] & 0xff) << 12) | ((h[19] & 0xff) << 4) | ((h[20] & 0xff) >> 4);
                long samples = ((long) (h[21] & 0x0f) << 32)
                        | ((long) (h[22] & 0xff) << 24) | ((long) (h[23] & 0xff) << 16)
                        | ((long) (h[24] & 0xff) << 8) | (h[25] & 0xff);
                if (rate > 0 && samples > 0) return (int) (samples / rate);
                return 0;
            }
            // OGG Vorbis/Opus are VBR: nominal bitrate does not
            // predict duration. Tail granule position decides.
            if (indexOf(h, n, new byte[]{1, 'v', 'o', 'r', 'b', 'i', 's'}) >= 0)
                return 0;
            // OGG Opus: no bitrate in header; tail granule decides
            if (indexOf(h, n, "OpusHead".getBytes("US-ASCII")) >= 0) return 0;
            // WAV: byte rate + data chunk size
            if (n >= 44 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F') {
                long byteRate = le32(h, 28);
                int di = indexOf(h, n, "data".getBytes("US-ASCII"));
                long dataBytes = di >= 0 && di + 8 <= n ? le32(h, di + 4) : total;
                if (byteRate > 0 && dataBytes > 0)
                    return (int) Math.min(dataBytes, total) / (int) Math.max(1, byteRate);
                return 0;
            }
            // MP4/M4A mvhd (validated, head or tail buffer)
            int mp4 = mvhdSec(h, n);
            if (mp4 > 0) return mp4;
            if (isMp4(h, n)) return 0;
            // ADTS AAC: average over consecutive frames in head
            if ((h[0] & 0xff) == 0xff && (h[1] & 0xf6) == 0xf0 && n >= 7) {
                int[] rates = {96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
                long bytes = 0; long samples = 0; int pos = 0; int rate = 0;
                while (pos + 7 <= n && bytes < 32768) {
                    if ((h[pos] & 0xff) != 0xff || (h[pos + 1] & 0xf6) != 0xf0) break;
                    int sfi = (h[pos + 2] >> 2) & 0x0f;
                    int frameLen = ((h[pos + 3] & 0x03) << 11)
                            | ((h[pos + 4] & 0xff) << 3) | ((h[pos + 5] & 0xff) >> 5);
                    int blocks = (h[pos + 6] & 0x03) + 1;
                    if (sfi >= rates.length || frameLen <= 7) break;
                    rate = rates[sfi];
                    bytes += frameLen;
                    samples += 1024L * blocks;
                    pos += frameLen;
                }
                if (rate > 0 && bytes > 0 && samples > 0) {
                    double secPerByte = (samples / (double) rate) / bytes;
                    return (int) (total * secPerByte);
                }
                return 0;
            }
            // MP3 (ID3v2 skip, Xing/Info exact, else first-frame CBR)
            int off = 0;
            if (h[0] == 'I' && h[1] == 'D' && h[2] == '3' && n >= 10) {
                int size = ((h[6] & 0x7f) << 21) | ((h[7] & 0x7f) << 14)
                        | ((h[8] & 0x7f) << 7) | (h[9] & 0x7f);
                off = 10 + size + ((h[5] & 0x10) != 0 ? 10 : 0);
                if (off >= n) return 0;
            }
            int[] br1 = {0,32,40,48,56,64,80,96,112,128,160,192,224,256,320,0};
            int[] br2 = {0,8,16,24,32,40,48,56,64,80,96,112,128,144,160,0};
            for (int i = off; i + 4 <= n && i < off + 8192; i++) {
                if ((h[i] & 0xff) != 0xff || (h[i + 1] & 0xe0) != 0xe0) continue;
                int ver = (h[i + 1] >> 3) & 3;
                int layer = (h[i + 1] >> 1) & 3;
                if (ver == 1 || layer != 1) continue;
                int bri = (h[i + 2] >> 4) & 0x0f;
                int sri = (h[i + 2] >> 2) & 3;
                if (bri == 0 || bri == 15 || sri == 3) continue;
                int kbps = (ver == 3 ? br1 : br2)[bri];
                if (kbps <= 0) continue;
                int[] rates = ver == 3 ? new int[]{44100,48000,32000}
                        : ver == 2 ? new int[]{22050,24000,16000}
                        : new int[]{11025,12000,8000};
                int rate = rates[sri];
                boolean mono = ((h[i + 3] >> 6) & 3) == 3;
                int xoff = i + 4 + (ver == 3 ? (mono ? 17 : 32) : (mono ? 9 : 17));
                if (xoff + 12 <= n
                        && ((h[xoff]=='X'&&h[xoff+1]=='i'&&h[xoff+2]=='n'&&h[xoff+3]=='g')
                         || (h[xoff]=='I'&&h[xoff+1]=='n'&&h[xoff+2]=='f'&&h[xoff+3]=='o'))) {
                    int flags = (int) be32(h, xoff + 4);
                    if ((flags & 1) != 0) {
                        long frames = be32(h, xoff + 8);
                        if (frames > 0 && rate > 0) {
                            int spf = ver == 3 ? 1152 : 576;
                            return (int) (frames * spf / rate);
                        }
                    }
                }
                long audioBytes = total - i;
                if (audioBytes <= 0) return 0;
                return (int) (audioBytes * 8 / (kbps * 1000L));
            }
            return 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Duration from a tail buffer: OGG last granule, MP4 mvhd. */
    public static int tailSec(byte[] h, int n, int sampleRateHint) {
        try {
            if (h == null || n < 27) return 0;
            int mp4 = mvhdSec(h, n);
            if (mp4 > 0) return mp4;
            int rate = sampleRateHint > 0 ? sampleRateHint : 48000;
            for (int i = n - 27; i >= 0; i--) {
                if (h[i] == 'O' && h[i+1] == 'g' && h[i+2] == 'g' && h[i+3] == 'S') {
                    long granule = le64(h, i + 6);
                    if (granule > 0 && granule < (1L << 62))
                        return (int) (granule / rate);
                    // granule -1 page (no completed packet): keep scanning
                }
            }
            return 0;
        } catch (Throwable t) { return 0; }
    }

    private static int mvhdSec(byte[] h, int n) {
        for (int i = 4; i + 36 <= n; i++) {
            if (h[i] != 'm' || h[i+1] != 'v' || h[i+2] != 'h' || h[i+3] != 'd') continue;
            long boxSize = be32(h, i - 4);
            if (boxSize < 32 || boxSize > 4096) continue;
            int ver = h[i + 4] & 0xff;
            long timescale, dur;
            // mvhd body after type: ver/flags, creation,
            // modification, timescale, duration.
            if (ver == 1) {
                if (i + 36 > n) continue;
                timescale = be32(h, i + 24);
                dur = (be32(h, i + 28) << 32) | be32(h, i + 32);
            } else if (ver == 0) {
                timescale = be32(h, i + 16);
                dur = be32(h, i + 20);
            } else continue;
            if (timescale < 10 || timescale > 1000000 || dur <= 0) continue;
            long sec = dur / timescale;
            if (sec >= 3 && sec <= 14400) return (int) sec;
        }
        return 0;
    }

    private static boolean isMp4(byte[] h, int n) {
        return n >= 12 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p';
    }

    private static int indexOf(byte[] h, int n, byte[] pat) {
        outer:
        for (int i = 0; i + pat.length <= n; i++) {
            for (int j = 0; j < pat.length; j++)
                if (h[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }
    private static long le32(byte[] h, int o) {
        return (h[o] & 0xffL) | ((h[o+1] & 0xffL) << 8)
                | ((h[o+2] & 0xffL) << 16) | ((h[o+3] & 0xffL) << 24);
    }
    private static long le64(byte[] h, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (h[o + i] & 0xffL);
        return v;
    }
    private static long be32(byte[] h, int o) {
        return ((h[o] & 0xffL) << 24) | ((h[o+1] & 0xffL) << 16)
                | ((h[o+2] & 0xffL) << 8) | (h[o+3] & 0xffL);
    }

    static String extOf(byte[] h, int n, String ctype, String url) {
        try {
            if (n >= 4 && h[0]=='f' && h[1]=='L' && h[2]=='a' && h[3]=='C') return "flac";
            if (n >= 4 && h[0]=='O' && h[1]=='g' && h[2]=='g' && h[3]=='S')
                return indexOf(h, n, "OpusHead".getBytes("US-ASCII")) >= 0 ? "opus" : "ogg";
            if (isMp4(h, n)) return "m4a";
            if (n >= 4 && h[0]=='R' && h[1]=='I' && h[2]=='F' && h[3]=='F') return "wav";
            if (n >= 3 && h[0]=='I' && h[1]=='D' && h[2]=='3') return "mp3";
            if (n >= 2 && (h[0]&0xff)==0xff && (h[1]&0xf6)==0xf0) return "aac";
            if (n >= 2 && (h[0]&0xff)==0xff && (h[1]&0xe0)==0xe0) return "mp3";
        } catch (Throwable ignored) {}
        String s = ((ctype == null ? "" : ctype) + " " + (url == null ? "" : url))
                .toLowerCase(Locale.ROOT);
        if (s.contains("flac")) return "flac";
        if (s.contains("opus")) return "opus";
        if (s.contains("ogg") || s.contains("vorbis")) return "ogg";
        if (s.contains("mp4") || s.contains("m4a")) return "m4a";
        if (s.contains("aac")) return "aac";
        if (s.contains("wav")) return "wav";
        return "mp3";
    }

    /** Preview judgement. Known duration decides; unknown
     *  duration falls back to a per-container size gate so a
     *  full-size file is not discarded for an unparsable
     *  header, while a short preview (30-45s) still fails
     *  the gate at its container's plausible bitrate floor. */
    public static boolean isPreview(int act, int dur, long total, String ext) {
        if (act > 0 && (dur <= 0 || act <= dur + 30)) {
            if (dur <= 0) return act < 75;
            return !(dur - act <= 5 && act * 100 >= dur * 95);
        }
        // unknown / implausible duration: size plausibility
        if (total < 200000) return true;
        if (dur <= 0) return total < 500000;
        long perSec;
        if ("flac".equals(ext)) perSec = 60000;       // >=480kbps
        else if ("wav".equals(ext)) perSec = 100000;  // PCM floor
        else if ("mp3".equals(ext)) perSec = 12000;   // >=96kbps
        else perSec = 5000;                            // ogg/opus/aac/m4a >=40kbps
        return total < dur * perSec;
    }

    // ---------- network probe ----------
    private static final class Resp {
        int code; String ctype; long total; byte[] body; String finalUrl;
    }

    /** Bytes actually needed from the head to judge duration.
     *  Cold-start: reading the full 64KB before verdict cost
     *  48KB of transfer on every song (240ms at 200KB/s).
     *  FLAC/WAV/ADTS/OGG/MP4 headers decide within 16KB
     *  (OGG/MP4-unknown go to the tail probe anyway); MP3
     *  needs past the ID3 tag to the first frame/Xing. */
    private static int headTarget(byte[] h, int n) {
        if (n < 16) return HEAD;
        if (h[0] == 'I' && h[1] == 'D' && h[2] == '3' && n >= 10) {
            int size = ((h[6] & 0x7f) << 21) | ((h[7] & 0x7f) << 14)
                    | ((h[8] & 0x7f) << 7) | (h[9] & 0x7f);
            int need = 10 + size + ((h[5] & 0x10) != 0 ? 10 : 0) + 8192;
            return Math.max(16384, Math.min(HEAD, need));
        }
        return 16384;
    }

    private static Resp fetch(String url, String range) throws Exception {
        return fetch(url, range, false);
    }

    private static Resp fetch(String url, String range,
                              boolean headMode) throws Exception {
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36");
            if (range != null) c.setRequestProperty("Range", range);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) break;
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            Resp r = new Resp();
            r.code = code;
            r.finalUrl = cur;
            r.ctype = c.getContentType();
            String cr = c.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                try { r.total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
                catch (Throwable ignored) {}
            }
            if (r.total <= 0 && code == 200) {
                long cl = c.getContentLengthLong();
                if (cl > 0) r.total = cl;
            }
            if (code >= 200 && code < 300) {
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                int target = HEAD;
                while (bos.size() < target && (n = in.read(buf, 0,
                        Math.min(buf.length, target - bos.size()))) > 0) {
                    bos.write(buf, 0, n);
                    if (headMode && bos.size() >= 8192)
                        target = headTarget(bos.toByteArray(),
                                bos.size());
                }
                in.close();
                r.body = bos.toByteArray();
                if (r.total <= 0 && r.body.length < HEAD) r.total = r.body.length;
            }
            c.disconnect();
            return r;
        }
        return null;
    }

    /** Probe a candidate audio URL. Returns PlaybackSource
     *  (preview flag set honestly) or null when the URL is
     *  not usable audio at all. Cached 180s per src+dur+url;
     *  failures are not cached.
     *
     *  Deliberate trade-off (job3-task5, inspector follow-up):
     *  the old inline probe in PlaybackResolver first consulted
     *  klProbeCacheGet/Put and rewrote the URL through
     *  CdnProxy.audio() before fetching; this probeUrl does
     *  neither, on purpose:
     *  - Cache: not dropped, replaced. CACHE below is the same
     *    contract as the old klProbeCache path -- key
     *    name|dur|url, 180s TTL (old 0x2bf20 ms), clear when
     *    size > 128, failures never cached. The old
     *    klProbeCache* methods still exist in
     *    PlaybackResolver.smali but now have no caller; do not
     *    resurrect them alongside CACHE or the two caches will
     *    disagree about preview verdicts.
     *  - CdnProxy.audio(): currently disabled direct --
     *    CdnProxy.smali audio() logs
     *    "cdnproxy-audio-disabled direct" and returns its input
     *    unchanged (img() still wraps; audio does not), so
     *    calling it here would change nothing except a log
     *    line. klprobe.java is also compiled standalone
     *    (android.jar + stubs, no CdnProxy Java source), so a
     *    direct reference would need a new stub whose signature
     *    could drift from the Kotlin object unnoticed.
     *  WARNING, re-enabling the CDN audio proxy: if
     *  CdnProxy.audio() ever wraps again, this method MUST be
     *  updated in the same change -- probe fetch (head + tail)
     *  and the PlaybackSource URL returned below (r.finalUrl)
     *  must both go through the proxy, otherwise probe will
     *  silently bypass it and judge direct-CDN reachability
     *  while playback uses the proxy (or vice versa). Restore
     *  the call here (reflection like log() above, or a stub
     *  verified against CdnProxy.smali) and re-verify on a
     *  real device; do not just flip CdnProxy back on. */
    public static PlaybackSource probeUrl(String url, int dur, String name) {
        try {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://")))
                return null;
            String key = "klprobe-v3|" + name + "|" + dur + "|" + url;
            Object[] hit = CACHE.get(key);
            if (hit != null && (Long) hit[1] > System.currentTimeMillis())
                return (PlaybackSource) hit[0];
            long tProbe = System.currentTimeMillis();
            Resp r = fetch(url, "bytes=0-" + (HEAD - 1), true);
            if (r != null && r.code == 416) r = fetch(url, null);
            if (r == null || r.body == null || r.body.length < 16) {
                log("klprobe fail src=" + name + " code=" + (r == null ? -1 : r.code));
                return null;
            }
            String ctype = r.ctype == null ? "" : r.ctype.toLowerCase(Locale.ROOT);
            if (ctype.startsWith("text/") || ctype.contains("json") || ctype.contains("html")) {
                log("klprobe reject-ctype src=" + name + " ctype=" + ctype);
                return null;
            }
            if (r.total > 0 && r.total < 20000) return null;
            byte[] head = r.body;
            int act = actualSec(head, head.length, r.total);
            String ext = extOf(head, head.length, ctype, r.finalUrl);
            if (act <= 0 || (dur > 0 && act > dur + 30)) {
                try {
                    byte[] tailBody = null;
                    if (r.total > 0 && head.length >= r.total) {
                        tailBody = head; // whole file already read
                    } else if (r.total > HEAD) {
                        Resp tail = fetch(r.finalUrl,
                                "bytes=" + (r.total - HEAD) + "-" + (r.total - 1));
                        if (tail != null) tailBody = tail.body;
                    }
                    if (tailBody != null && tailBody.length >= 27) {
                        int rate = "opus".equals(ext) ? 48000 : vorbisRate(head);
                        int t = tailSec(tailBody, tailBody.length, rate);
                        if (t > 0) act = t;
                    }
                } catch (Throwable ignored) {}
            }
            boolean preview = isPreview(act, dur, r.total, ext);
            String mime = ctype.length() > 0 ? ctype.split(";")[0].trim() : "";
            PlaybackSource src = new PlaybackSource(r.finalUrl,
                    name == null ? "" : name, r.total, mime, preview, ext);
            log("klprobe src=" + name + " dur=" + dur + " act=" + act
                    + " total=" + r.total + " ext=" + ext + " preview=" + preview
                    + " headBytes=" + head.length
                    + " ms=" + (System.currentTimeMillis() - tProbe));
            if (CACHE.size() > 128) CACHE.clear();
            CACHE.put(key, new Object[]{src,
                    System.currentTimeMillis() + 180000L});
            return src;
        } catch (Throwable t) {
            log("klprobe exc src=" + name + " " + t);
            return null;
        }
    }

    private static int vorbisRate(byte[] h) {
        try {
            int vi = indexOf(h, h.length, new byte[]{1, 'v', 'o', 'r', 'b', 'i', 's'});
            if (vi >= 0 && vi + 16 <= h.length) {
                long rate = le32(h, vi + 12);
                if (rate >= 8000 && rate <= 192000) return (int) rate;
            }
        } catch (Throwable ignored) {}
        return 44100;
    }
}
