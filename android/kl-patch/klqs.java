package com.klmusic.app.data;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;
/** Qishui (qs) via LX/星海 backend. Interface reference:
* dialen2/lx-music-source (LX custom source, qs.php search +
* /lx/api/?source=qs), xcqm12/qlm-music (MIT). Self-written.
* Only qs source added. */
public class klqs {
static volatile String keyword="";
public static void remember(String k){ if(k!=null) keyword=k;}
public static String currentKeyword(){ return keyword; }
static String enc(String s){ try{return URLEncoder.encode(s==null?"":s,"UTF-8");}catch(Exception e){return "";}}
static String token(){
String p="{\"device_id\":\"klmusic\",\"ip\":\"0.0.0.0\",\"timestamp\":"+(System.currentTimeMillis()/1000)+",\"random\":\""+Long.toString((long)(Math.random()*1e10),36)+"\"}";
return android.util.Base64.encodeToString(p.getBytes(),android.util.Base64.NO_WRAP);
}
static JSONObject get(String url) throws Exception {
HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
c.setConnectTimeout(8000); c.setReadTimeout(12000);
c.setRequestProperty("User-Agent","lx-music");
c.setRequestProperty("X-Token",token());
c.setRequestProperty("X-Client","KLMusic/qs");
InputStream in=c.getInputStream(); ByteArrayOutputStream o=new ByteArrayOutputStream();
byte[] b=new byte[8192]; int n; while((n=in.read(b))>0)o.write(b,0,n);
in.close(); c.disconnect();
return new JSONObject(o.toString("UTF-8"));
}
static final String[] HOSTS={"yy.kxwa.top","zrcdy.dpdns.org"};
static JSONArray search(String kw){
for(String h:HOSTS){ try{
JSONObject d=get("https://"+h+"/lx/api/qs.php?action=search&keywords="+enc(kw)+"&page=1");
if(d.optInt("code")==200){ JSONArray l=d.optJSONArray("list"); if(l!=null&&l.length()>0)return l;}
}catch(Exception ignored){}}
return null;
}
/** Merge qishui results into search list (Song objects via reflection). */
public static void merge(List list){
try{
String kw=keyword; if(list==null||kw==null||kw.trim().isEmpty())return;
JSONArray arr=search(kw.trim()); if(arr==null)return;
Class<?> songCls=Class.forName("com.klmusic.app.data.Song");
java.lang.reflect.Constructor<?> ctor=songCls.getConstructor(String.class,String.class,String.class,String.class,int.class,String.class,List.class,boolean.class);
Set<String> seen=new HashSet<String>();
for(Object o:list){ try{seen.add(((String)o.getClass().getMethod("getTitle").invoke(o))+"|"+o.getClass().getMethod("getArtist").invoke(o));}catch(Exception ignored){}}
int added=0;
for(int i=0;i<arr.length()&&added<10;i++){
JSONObject it=arr.optJSONObject(i); if(it==null)continue;
String name=it.optString("name"),artist=it.optString("artist");
if(name.isEmpty()||seen.contains(name+"|"+artist))continue;
// Plain title+artist can hide a DJ/remix recording in the
// album (e.g. 江南/林俊杰 on "SOT电Remix专辑"); inserting it
// as a search entry makes clicking the "original" play DJ.
// Skip variant-marked entries unless the user searched for
// a variant themselves.
if(!klresolve.variantText(kw)
&&(klresolve.variantText(name)||klresolve.variantText(artist)
||klresolve.albumVariant(it.optString("album"))))continue;
int dur=(int)(it.optLong("duration")/1000);
Object s=ctor.newInstance("qs:"+it.optString("id"),name,artist,it.optString("album"),dur,it.optString("cover"),Arrays.asList("128k","320k"),false);
list.add(added,s); added++;
}
}catch(Exception ignored){}
}
static String norm(String s){ return s==null?"":s.replaceAll("[\\s()\\[\\]（）·\\-_.,!！，。、'\"~～:：;；/\\\\|]","").toLowerCase();}
/** Resolve full playback URL; strict title+artist, duration<=5s when known. */
public static String url(String title,String artist,int dur,String rid){
return url(title,artist,dur,rid,"");
}
public static String url(String title,String artist,int dur,String rid,String album){
try{
String id=null; int candDur=0;
boolean reqVar=klresolve.variantText(title)||klresolve.variantText(artist);
if(rid!=null&&rid.startsWith("qs:")){
// A stored qs: entry (playlist/favourite) can be a DJ/remix
// recording with plain title+artist and the marker only in
// its album (e.g. 江南/林俊杰 on "SOT电Remix专辑"); taking the
// id directly played DJ for a plain-labelled entry. Verify
// before direct use: actively chosen variant (marker in
// title/artist) or a known-clean album may go direct; a
// variant album never does; an unknown album is looked up by
// id in search results, and if it cannot be verified the rid
// is not used at all -- resolution falls through to the clean
// search below (original candidate or unable-to-play).
String ridId=rid.substring(3);
if(reqVar||(album!=null&&!album.isEmpty()&&!klresolve.albumVariant(album))){
id=ridId; candDur=dur;
}else if(album==null||album.isEmpty()){
JSONArray arr=search((title+" "+artist).trim());
if(arr!=null)for(int i=0;i<arr.length();i++){
JSONObject it=arr.optJSONObject(i); if(it==null)continue;
if(!ridId.equals(it.optString("id")))continue;
if(!klresolve.variantText(it.optString("name"))
&&!klresolve.variantText(it.optString("artist"))
&&!klresolve.albumVariant(it.optString("album"))){
id=ridId; candDur=dur;
}
break;
}
}
}
if(id==null){
JSONArray arr=search(title); if(arr==null)return null;
for(int i=0;i<arr.length();i++){
JSONObject it=arr.optJSONObject(i); if(it==null)continue;
if(!norm(it.optString("name")).equals(norm(title)))continue;
// Variant marker may hide in candidate artist/album while
// the title stays plain; never substitute DJ for original.
// Actively chosen variant (marker in requested title/artist)
// stays eligible.
if(!reqVar
&&(klresolve.variantText(it.optString("name"))
||klresolve.variantText(it.optString("artist"))
||klresolve.albumVariant(it.optString("album"))))continue;
String a=norm(it.optString("artist")),w=norm(artist);
if(!w.isEmpty()&&!a.contains(w)&&!w.contains(a))continue;
int cd=(int)(it.optLong("duration")/1000);
if(dur>0&&(cd<=0||Math.abs(cd-dur)>2))continue;
id=it.optString("id"); candDur=cd; break;
}
if(id==null)return null;
}
for(String h:HOSTS){ try{
JSONObject d=get("https://"+h+"/lx/api/?source=qs&quality="+(klresolve.effQ("qs", klresolve.globalQ())>=2?"highest":(klresolve.effQ("qs", klresolve.globalQ())==1?"320k":"128k"))+"&songmid="+enc(id)+"&name="+enc(title)+"&singer="+enc(artist));
String u=d.optString("url"); if(u.isEmpty())u=d.optJSONObject("data")==null?"":d.optJSONObject("data").optString("url");
long br=d.optLong("bitrate"); if(br==0&&d.optJSONObject("data")!=null)br=d.optJSONObject("data").optLong("bitrate");
int sec=candDur>0?candDur:dur;
if(d.optInt("code")==200&&u.startsWith("http")){
if(br>0&&sec>0&&(br/8)*sec<Math.max(128000,sec*3000))continue;
return u;
}
}catch(Exception ignored){}}
}catch(Exception ignored){}
return null;
}
}
