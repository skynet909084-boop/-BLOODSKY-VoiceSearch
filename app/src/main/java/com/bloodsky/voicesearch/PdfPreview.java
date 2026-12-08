package com.bloodsky.voicesearch;

import android.content.Context;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

final class PdfPreview {
 static File folder(Context c){return new File(c.getFilesDir(),"original-pdfs");}
 static File source(Context c,String name){
  try{
   byte[] hash=MessageDigest.getInstance("SHA-256").digest(name.getBytes("UTF-8"));
   StringBuilder b=new StringBuilder();for(byte v:hash)b.append(String.format(Locale.ROOT,"%02x",v&255));
   return new File(folder(c),b.toString()+".pdf");
  }catch(Exception e){throw new IllegalStateException(e);}
 }
 static boolean isPdf(String name){return name.toLowerCase(Locale.ROOT).endsWith(".pdf");}
 static void store(Context c,Uri uri,String name)throws IOException{
  File dir=folder(c);if(!dir.exists()&&!dir.mkdirs())throw new IOException("Не удалось создать папку PDF");
  File target=source(c,name),tmp=File.createTempFile("import-",".tmp",dir);
  try{
   try(InputStream in=c.getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(tmp)){
    if(in==null)throw new IOException("PDF недоступен");
    byte[] buf=new byte[65536];int n;long total=0;
    while((n=in.read(buf))!=-1){total+=n;if(total>512L*1024*1024)throw new IOException("PDF превышает 512 МБ");out.write(buf,0,n);}
   }
   if(!tmp.renameTo(target))throw new IOException("Не удалось сохранить оригинал PDF");
  }finally{tmp.delete();}
 }
 static void clear(Context c){File[] files=folder(c).listFiles();if(files!=null)for(File file:files)file.delete();}
 static int pageNumber(DocumentReader.Passage p){
  if(!isPdf(p.file)||!p.location.startsWith("Страница "))return -1;
  try{return Integer.parseInt(p.location.substring("Страница ".length()));}catch(Exception e){return -1;}
 }
 static final class Line {
  final String text;final float y;
  Line(String t,float y){this.text=t;this.y=y;}
 }
 static final class Locator extends PDFTextStripper {
  final List<Line> lines=new ArrayList<>();
  Locator(int page)throws IOException{setSortByPosition(true);setStartPage(page);setEndPage(page);}
  @Override protected void writeString(String text,List<TextPosition> positions)throws IOException{
   if(text==null||text.trim().isEmpty()||positions==null||positions.isEmpty())return;
   float y=Float.MAX_VALUE;
   for(TextPosition p:positions)y=Math.min(y,p.getYDirAdj()-p.getHeightDir());
   if(!Float.isNaN(y)&&!Float.isInfinite(y))lines.add(new Line(text,Math.max(0,y)));
  }
 }
 static float locate(File file,int page,String query,String passage)throws IOException{
  try(PDDocument doc=PDDocument.load(file)){
   if(page<1||page>doc.getNumberOfPages())return -1;
   PDPage p=doc.getPage(page-1);
   // Direction-adjusted text coordinates are not reliable for every rotated page.
   if(p.getRotation()%360!=0)return -1;
   float height=p.getCropBox().getHeight();if(height<=0)return -1;
   Locator locator=new Locator(page);locator.getText(doc);
   List<Line> lines=locator.lines;if(lines.isEmpty())return -1;
   ArrayList<DocumentReader.Passage> candidates=new ArrayList<>();
   IdentityHashMap<DocumentReader.Passage,Integer> starts=new IdentityHashMap<>();
   for(int i=0;i<lines.size();i++){
    StringBuilder b=new StringBuilder();
    for(int k=i;k<Math.min(lines.size(),i+4);k++){
     if(k>i)b.append(' ');b.append(lines.get(k).text);
     DocumentReader.Passage c=new DocumentReader.Passage("","",b.toString());
     candidates.add(c);starts.put(c,i);
    }
   }
   List<SearchEngine.Hit> hits=SearchEngine.search(candidates,query);
   if(hits.isEmpty())return -1;
   String[] words=SearchEngine.norm(query).split(" ");
   double best=-1;int winner=-1;
   for(SearchEngine.Hit h:hits){
    int i=starts.get(h.p);
    String first=SearchEngine.norm(lines.get(i).text);
    int matched=0;
    for(String w:words)if(w.length()>3&&(first.contains(w)||first.contains(w.substring(0,w.length()-1))))matched++;
    String normalized=SearchEngine.norm(h.p.text);
    double context=SearchEngine.norm(passage).contains(normalized)?0.04:0;
    double score=h.score+Math.min(matched,4)*0.035+context-Math.min(500,h.p.text.length())*0.00015;
    if(score>best){best=score;winner=i;}
   }
   if(winner<0)return -1;
   return Math.min(1f,Math.max(0f,(lines.get(winner).y-22f)/height));
  }
 }
 static final class Result {
  final Bitmap page,next; final boolean localized;
  Result(Bitmap page,Bitmap next,boolean localized){this.page=page;this.next=next;this.localized=localized;}
  void recycle(){if(page!=null&&!page.isRecycled())page.recycle();if(next!=null&&!next.isRecycled())next.recycle();}
 }
 static Bitmap renderPage(PdfRenderer renderer,int index,float start,float end,int width){
  try(PdfRenderer.Page page=renderer.openPage(index)){
   int w=Math.max(1,Math.min(width,1800));
   int h=Math.max(1,(int)Math.ceil((double)page.getHeight()*w/page.getWidth()));
   if(h>3500){w=Math.max(1,(int)((double)w*3500/h));h=3500;}
   Bitmap full=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
   full.eraseColor(Color.WHITE);
   try{
    page.render(full,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
    int y=Math.max(0,Math.min(h-1,(int)(start*h)));
    int bottom=Math.max(y+1,Math.min(h,(int)Math.ceil(end*h)));
    if(y==0&&bottom==h)return full;
    Bitmap part=Bitmap.createBitmap(full,0,y,w,bottom-y);
    if(part!=full)full.recycle();return part;
   }catch(RuntimeException e){full.recycle();throw e;}
  }
 }
 static Result render(Context c,DocumentReader.Passage p,String query,int width)throws IOException{
  File file=source(c,p.file);int page=pageNumber(p);
  if(!file.isFile()||page<1)throw new IOException("Оригинал PDF не сохранён. Добавьте файл ещё раз.");
  float start=-1;
  try{start=locate(file,page,query,p.text);}catch(Exception ignored){}
  boolean localized=start>=0;float from=localized?start:0;
  try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
      PdfRenderer renderer=new PdfRenderer(fd)){
   if(page>renderer.getPageCount())throw new IOException("Страница недоступна");
   Bitmap image=renderPage(renderer,page-1,from,1f,width),next=null;
   try{
    if(from>0.42f&&page<renderer.getPageCount())next=renderPage(renderer,page,0f,0.65f,width);
    return new Result(image,next,localized);
   }catch(RuntimeException e){image.recycle();if(next!=null)next.recycle();throw e;}
  }
 }
}
