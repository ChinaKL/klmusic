package com.klmusic.app.data;
import java.io.*;
import java.net.*;
import org.json.*;
/** YouTube fallback via idle backup servers (main server not used).
 * Server searches InnerTube, picks full original, proxies AAC stream.
 * Interface reference: Metrolist/Wren (GPL-3.0) InnerTube approach,
 * self-written. Only used when Kuwo/Kugou/Netease/Qishui have no
 * complete original. */
public class klyt {
static final String[] HOSTS = {
  "https://chinakl.cheapcheaphosting.com",
  "https://klmusic.up.railway.app",
  "https://chinakl-node.fadehost.app",
  "https://no85z549-express-chinakl-node.apps-5.websson.cloud"
};
static String enc(String s){ try{return URLEncoder.encode(s==null?"":s,"UTF-8");}catch(Exception e){return "";} }
/** Returns proxied stream URL on backup server, or null. */
public static String url(String title, String artist, int dur){
  for (String host : HOSTS) {
    try {
      String u = host + "/api/yt/resolve?title=" + enc(title)
        + "&artist=" + enc(artist) + "&dur=" + dur;
      HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
      c.setConnectTimeout(6000); c.setReadTimeout(20000);
      c.setRequestProperty("User-Agent", "KLMusic");
      try { c.setRequestProperty("X-App-Key", com.klmusic.app.klnet.KEY); }
      catch (Throwable ignored) {}
      int code = c.getResponseCode();
      if (code != 200) { c.disconnect(); continue; }
      InputStream in = c.getInputStream();
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      byte[] b = new byte[8192]; int n;
      while ((n = in.read(b)) > 0) o.write(b, 0, n);
      in.close(); c.disconnect();
      JSONObject d = new JSONObject(o.toString("UTF-8"));
      if (!d.optBoolean("ok")) continue;
      int cd = d.optInt("duration");
      if (dur > 0 && cd > 0 && Math.abs(cd - dur) > 10) continue;
      long size = d.optLong("size");
      int sec = cd > 0 ? cd : dur;
      if (size > 0 && sec > 0 && size < sec * 6000L) continue; // preview guard
      String stream = d.optString("stream");
      if (stream.startsWith("/")) return host + stream;
    } catch (Exception ignored) {}
  }
  return null;
}
}
