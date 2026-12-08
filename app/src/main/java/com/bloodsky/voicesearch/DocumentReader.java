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
  final String file, location, text;
  Passage(String f,String l,String t){file=f;location=l;text=t;}
 }
 static List<Passage> read(Context c,Uri uri,String name) throws Exception {
  ArrayList<Passage> result=new ArrayList<>();
  String lower=name.toLowerCase(Locale.ROOT);
  try(InputStream in=c.getContentResolver().openInputStream(uri)){
   if(in==null) throw new IOException("Файл недоступен");
   if(lower.endsWith(".pdf")){
    try(PDDocument doc=PDDocument.load(in)){
     PDFTextStripper stripper=new PDFTextStripper();
     stripper.setSortByPosition(true);
     for(int page=1;page<=doc.getNumberOfPages();page++){
      stripper.setStartPage(page);stripper.setEndPage(page);
      add(result,name,"Страница "+page,stripper.getText(doc));
     }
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
      if(p.equals("word/document.xml")||p.equals("xl/sharedStrings.xml")||p.matches("xl/worksheets/sheet[0-9]+\\.xml")){
       ByteArrayOutputStream out=new ByteArrayOutputStream();
       copy(zip,out,32*1024*1024);total+=out.size();
       if(total>64*1024*1024)throw new IOException("Слишком большой документ");
       entries.put(p,out.toByteArray());
      }
      zip.closeEntry();
     }
    }
    if(lower.endsWith(".docx")){
     byte[] bytes=entries.get("word/document.xml");
     if(bytes==null)throw new IOException("Некорректный DOCX");
     XmlPullParser x=parser(bytes);StringBuilder para=new StringBuilder();int n=0;
     for(int k=x.getEventType();k!=XmlPullParser.END_DOCUMENT;k=x.next()){
      if(k==XmlPullParser.START_TAG&&x.getName().equals("t"))para.append(x.nextText());
      else if(k==XmlPullParser.START_TAG&&x.getName().equals("tab"))para.append(' ');
      else if(k==XmlPullParser.END_TAG&&x.getName().equals("p")){
       add(result,name,"Абзац "+(++n),para.toString());para.setLength(0);
      }
     }
    } else {
     List<String> shared=new ArrayList<>();
     if(entries.containsKey("xl/sharedStrings.xml")){
      XmlPullParser x=parser(entries.get("xl/sharedStrings.xml"));StringBuilder b=new StringBuilder();
      for(int k=x.getEventType();k!=XmlPullParser.END_DOCUMENT;k=x.next()){
       if(k==XmlPullParser.START_TAG&&x.getName().equals("t"))b.append(x.nextText());
       else if(k==XmlPullParser.END_TAG&&x.getName().equals("si")){shared.add(b.toString());b.setLength(0);}
      }
     }
     for(String p:entries.keySet()){
      if(!p.startsWith("xl/worksheets/"))continue;
      XmlPullParser x=parser(entries.get(p));StringBuilder row=new StringBuilder();String type="",number="",cell="";
      for(int k=x.getEventType();k!=XmlPullParser.END_DOCUMENT;k=x.next()){
       if(k==XmlPullParser.START_TAG){
        String tag=x.getName();
        if(tag.equals("row")){number=x.getAttributeValue(null,"r");row.setLength(0);}
        if(tag.equals("c")){type=x.getAttributeValue(null,"t");cell="";}
        if(tag.equals("v")){cell=x.nextText();if("s".equals(type)){try{cell=shared.get(Integer.parseInt(cell));}catch(Exception ignored){}}}
        if(tag.equals("t")&&"inlineStr".equals(type))cell+=x.nextText();
       } else if(k==XmlPullParser.END_TAG){
        if(x.getName().equals("c")){if(row.length()>0)row.append(" | ");row.append(cell);}
        if(x.getName().equals("row"))add(result,name,p.substring(14,p.length()-4)+" · Строка "+number,row.toString());
       }
      }
     }
    }
   }else throw new IOException("Поддерживаются PDF, DOCX, XLSX, TXT и CSV");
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
