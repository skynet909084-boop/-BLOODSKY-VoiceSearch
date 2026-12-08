package com.bloodsky.voicesearch;

import android.content.Context;
import android.net.Uri;
import android.util.Xml;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class DocumentReader {
 static class Passage {
  final String file, location, text, html;
  Passage(String f,String l,String t){this(f,l,t,"");}
  Passage(String f,String l,String t,String h){file=f;location=l;text=t;html=h==null?"":h;}
 }
 static List<Passage> read(Context c,Uri uri,String name) throws Exception {
  ArrayList<Passage> result=new ArrayList<>();
  String lower=name.toLowerCase(Locale.ROOT);
  if(lower.endsWith(".apk"))return ExamBank.read(c,uri);
  if(OcrReader.isImage(name)){add(result,name,"Изображение",OcrReader.readImage(c,uri));return result;}
  try(InputStream in=c.getContentResolver().openInputStream(uri)){
   if(in==null) throw new IOException("Файл недоступен");
   if(lower.endsWith(".pdf")){
    try(PDDocument doc=PDDocument.load(in)){
     PDFTextStripper stripper=new PDFTextStripper();
     stripper.setSortByPosition(true);
     List<Integer> scans=new ArrayList<>();
     for(int page=1;page<=doc.getNumberOfPages();page++){
      stripper.setStartPage(page);stripper.setEndPage(page);
      String text=stripper.getText(doc);if(SearchEngine.norm(text).length()<8)scans.add(page);else add(result,name,"Страница "+page,text);
     }
     if(!scans.isEmpty()){OcrReader.readPdf(c,uri,name,scans,result);result.sort(Comparator.comparingInt(p->PdfPreview.pageNumber(p)));}
    }
   } else if(lower.endsWith(".txt")||lower.endsWith(".csv")){
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    copy(in,out,32*1024*1024);
    add(result,name,"Текст",out.toString("UTF-8"));
   } else if(lower.endsWith(".docx")||lower.endsWith(".xlsx")){
    Map<String,byte[]> entries=new TreeMap<>();
    long total=0;
    try(ZipInputStream zip=new ZipInputStream(in)){
     ZipEntry e;
     while((e=zip.getNextEntry())!=null){
      String p=e.getName();
      if(p.equals("word/document.xml")||p.equals("word/styles.xml")||p.equals("xl/styles.xml")||p.equals("xl/sharedStrings.xml")||p.matches("xl/worksheets/sheet[0-9]+\\.xml")){
       ByteArrayOutputStream out=new ByteArrayOutputStream();
       copy(zip,out,32*1024*1024);total+=out.size();
       if(total>64*1024*1024)throw new IOException("Слишком большой документ");
       entries.put(p,out.toByteArray());
      }
      zip.closeEntry();
     }
    }
    if(lower.endsWith(".docx"))OfficeMarkup.readWord(entries,name,result);
    else OfficeMarkup.readExcel(entries,name,result);
   }else throw new IOException("Поддерживаются PDF, DOCX, XLSX, TXT, CSV, JPG, PNG, WEBP и APK с базой electro_db.db");
  }
  return result;
 }
 static XmlPullParser parser(byte[] bytes)throws Exception{
  XmlPullParser p=Xml.newPullParser();p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
  p.setInput(new ByteArrayInputStream(bytes),null);return p;
 }
 static void copy(InputStream in,OutputStream out,int max)throws IOException{
  byte[] buf=new byte[8192];int n,total=0;
  while((n=in.read(buf))!=-1){total+=n;if(total>max)throw new IOException("Слишком большой файл");out.write(buf,0,n);}
 }
 static void addRich(List<Passage> out,String file,String loc,String raw,String html){
  int before=out.size();add(out,file,loc,raw);
  for(int i=before;i<out.size();i++){Passage p=out.get(i);out.set(i,new Passage(p.file,p.location,p.text,html));}
 }
 static void add(List<Passage> out,String file,String loc,String raw){
  String t=raw.replace("\r\n","\n").replace("\r","\n").replaceAll("[\\t\\x0B\\f\\u00a0 ]+"," ").replaceAll(" *\\n *","\n").trim();
  if(t.isEmpty())return;
  for(int start=0;start<t.length();){
   int end=Math.min(start+480,t.length());
   if(end<t.length()){int space=t.lastIndexOf(' ',end);if(space>start+200)end=space;}
   out.add(new Passage(file,loc,t.substring(start,end).trim()));
   if(end==t.length())break;
   int next=Math.max(start+1,end-90);int space=t.indexOf(' ',next);start=space>=0&&space<end?space+1:next;
  }
 }
}
