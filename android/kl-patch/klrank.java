import java.util.*;
public class klrank {
 static String str(Object o,String m){try{Object v=o.getClass().getMethod(m).invoke(o);return v==null?"":v.toString();}catch(Exception e){return "";}}
 static int score(Object o){
  try{
   String t=str(o,"getTitle"), a=str(o,"getArtist"), al=str(o,"getAlbum");
   int d=(Integer)o.getClass().getMethod("getDurationSec").invoke(o);
   boolean inc=(Boolean)o.getClass().getMethod("getIncomplete").invoke(o);
   String s=(t+" "+a).toLowerCase(), alb=al.toLowerCase();
   int sc=0;
   try{ String kw=com.klmusic.app.data.klqs.currentKeyword();
    if(kw!=null){ kw=kw.trim().toLowerCase();
     if(kw.length()>=2){
      if(a.trim().toLowerCase().equals(kw)) sc+=300;
      else if(t.trim().toLowerCase().equals(kw)) sc+=260;
      else if(a.toLowerCase().contains(kw)||t.toLowerCase().contains(kw)) sc+=120;
     }} }catch(Exception ignored){}
   if(!t.contains("(")&&!t.contains("（")&&!t.contains("《")) sc+=50;
   String[] bad={"dj","remix","翻唱","live","演唱会","伴奏","纯音乐","改编","女生版","男生版","女声","男声","伤感版","破碎版","心碎版","撕裂","车载版","英文版","2.0","版）","版)","rework","cover","抖音版","热搜","片段","试听"};
   for(String b:bad) if(s.contains(b)) sc-=40;
   if(a.toLowerCase().contains("dj")) sc-=30;
   // Album-aware: test-disc / compilation reissues are not the canonical
   // original album version (e.g. Cai Qin "Dukou" on Huiwei test discs
   // scored equal to "Minge Cai Qin" before, flooding the top).
   String[] badAlbum={"试音","惠威","hivi","发烧","测试碟","低音炮","人声低音","煲机","音响测试","精选集","合辑","合集","群星","various"};
   for(String b:badAlbum) if(alb.contains(b)) sc-=45;
   // Plain title+artist can hide a DJ/remix recording in the
   // album (e.g. "中文慢摇舞曲", "SOT电Remix专辑"); demote it
   // below the true original entry. If the user searched for
   // a variant themselves, do not demote their chosen version.
   boolean kwVariant=false;
   try{ kwVariant=com.klmusic.app.data.klresolve.requestedVariantText(
        com.klmusic.app.data.klqs.currentKeyword());
   }catch(Exception ignored){}
   if(!kwVariant){
    // Same narrow strong-marker album table as the playback
    // gate (klresolve.albumVariant). The old wide table also
    // demoted bare 伤感/车载/钢琴/氛围/破碎/心碎 albums,
    // burying compilations that contain the original recording
    // (全年伤感歌曲大盘点 / 车载金唱盘) below variant entries.
    try{ if(com.klmusic.app.data.klresolve.albumVariant(al)) sc-=60;
    }catch(Exception ignored){}
    String[] varArtist={"remix","慢摇","电音","夜店","翻唱","伴奏"};
    for(String b:varArtist) if(a.toLowerCase().contains(b)){ sc-=40; break; }
   }
   // Artist's own album (album name contains artist, e.g. Minge Cai Qin)
   // is likelier the canonical original recording than a compilation.
   String aCore=a.trim().toLowerCase();
   if(aCore.length()>=2 && alb.contains(aCore)) sc+=18;
   if(al.trim().equals(t.trim())) sc+=8;
   if(inc) sc-=20;
   if(d>=120&&d<=360) sc+=10; else if(d<60) sc-=20;
   return sc;
  }catch(Exception e){return 0;}
 }
 public static void sort(List list){
  if(list==null) return;
  // Intercept plain-labelled variant entries in search results:
  // title/artist carry no marker but the album is a DJ/remix/
  // live album, so the entry would play the variant while
  // looking like the original. Remove it (same policy as
  // klqs.merge for Qishui entries) unless the user searched
  // for a variant themselves. Entries openly labelled variant
  // in title/artist stay. Playback of already-saved entries is
  // gated separately in PlaybackResolver/klresolve.
  try{
   boolean kwVariant=com.klmusic.app.data.klresolve.requestedVariantText(
       com.klmusic.app.data.klqs.currentKeyword());
   if(!kwVariant){
    Iterator it=list.iterator();
    while(it.hasNext()){
     Object o=it.next();
     String t=str(o,"getTitle"), a=str(o,"getArtist"), al=str(o,"getAlbum");
     if(!com.klmusic.app.data.klresolve.variantText(t)
        &&!com.klmusic.app.data.klresolve.variantText(a)
        &&com.klmusic.app.data.klresolve.albumVariant(al)) it.remove();
    }
   }
  }catch(Exception ignored){}
  Collections.sort(list,new Comparator(){public int compare(Object a,Object b){return score(b)-score(a);}});
 }
}
