package com.bloodsky.voicesearch;

import org.xmlpull.v1.XmlPullParser;
import android.text.TextUtils;
import java.io.*;
import java.util.*;

final class OfficeMarkup {
 static final class Node {
  final String tag;
  final Map<String,String> attrs=new HashMap<>();
  final List<Node> children=new ArrayList<>();
  final StringBuilder data=new StringBuilder();
  Node(String name){tag=name;}
  String attr(String key){return attrs.get(key);}
  Node child(String name){for(Node n:children)if(name.equals(n.tag))return n;return null;}
  List<Node> children(String name){ArrayList<Node> out=new ArrayList<>();for(Node n:children)if(name.equals(n.tag))out.add(n);return out;}
  String text(){return data.toString();}
 }
 static Node node(XmlPullParser p,int depth)throws Exception{
  if(depth>100)throw new IOException("Слишком глубокая XML-структура");
  Node n=new Node(p.getName());
  for(int i=0;i<p.getAttributeCount();i++)n.attrs.put(p.getAttributeName(i),p.getAttributeValue(i));
  for(int event=p.nextToken();event!=XmlPullParser.END_TAG;event=p.nextToken()){
   if(event==XmlPullParser.START_TAG)n.children.add(node(p,depth+1));
   else if(event==XmlPullParser.TEXT||event==XmlPullParser.CDSECT||event==XmlPullParser.ENTITY_REF){if(p.getText()!=null)n.data.append(p.getText());}
   else if(event==XmlPullParser.DOCDECL||event==XmlPullParser.END_DOCUMENT)throw new IOException("Некорректный XML");
  }
  return n;
 }
 static Node root(byte[] bytes)throws Exception{
  if(bytes==null)return null;
  XmlPullParser p=DocumentReader.parser(bytes);
  for(int e=p.getEventType();e!=XmlPullParser.END_DOCUMENT;e=p.nextToken()){
   if(e==XmlPullParser.DOCDECL)throw new IOException("DTD не поддерживается");
   if(e==XmlPullParser.START_TAG)return node(p,0);
  }
  return null;
 }
 static String value(Node n,String key){return n==null?null:n.attr(key);}
 static boolean enabled(Node n){if(n==null)return false;String v=n.attr("val");return !("0".equals(v)||"false".equalsIgnoreCase(v)||"off".equalsIgnoreCase(v)||"none".equalsIgnoreCase(v));}
 static String rgb(String value){
  if(value==null)return null;
  if(value.matches("(?i)[0-9a-f]{8}"))value=value.substring(2);
  return value.matches("(?i)[0-9a-f]{6}")?"#"+value:null;
 }
 static String highlight(String value){
  if(value==null)return null;
  switch(value.toLowerCase(Locale.ROOT)){
   case "yellow":return "#FFFF00";case "green":return "#00FF00";case "cyan":return "#00FFFF";
   case "magenta":return "#FF00FF";case "blue":return "#0000FF";case "red":return "#FF0000";
   case "darkblue":return "#000080";case "darkcyan":return "#008080";case "darkgreen":return "#008000";
   case "darkmagenta":return "#800080";case "darkred":return "#800000";case "darkyellow":return "#808000";
   case "darkgray":return "#808080";case "lightgray":return "#C0C0C0";case "black":return "#000000";case "white":return "#FFFFFF";
   default:return null;
  }
 }
 static final class Style {
  String fg,bg,font;boolean bold,italic,underline,strike;
  Style copy(){Style s=new Style();s.fg=fg;s.bg=bg;s.font=font;s.bold=bold;s.italic=italic;s.underline=underline;s.strike=strike;return s;}
  String wrap(String html){
   if(html.isEmpty())return html;
   String css=(fg==null?"":"color:"+fg+";")+(bg==null?"":"background-color:"+bg+";");
   if(!css.isEmpty())html="<span style=\""+css+"\">"+html+"</span>";
   if(bold)html="<b>"+html+"</b>";if(italic)html="<i>"+html+"</i>";if(underline)html="<u>"+html+"</u>";if(strike)html="<s>"+html+"</s>";
   return html;
  }
 }
 static final class Rich {
  final StringBuilder text=new StringBuilder(),html=new StringBuilder();
  void append(String s,Style style){
   if(s==null||s.isEmpty())return;
   text.append(s);html.append(style.wrap(TextUtils.htmlEncode(s).replace("\r\n","\n").replace("\r","\n").replace("\n","<br>").replace("\t","&nbsp;&nbsp;")));
  }
  void append(Rich other,Style style){text.append(other.text);html.append(style.wrap(other.html.toString()));}
 }
 static void wordProps(Style s,Node p){
  if(p==null)return;
  if(p.child("b")!=null)s.bold=enabled(p.child("b"));
  if(p.child("i")!=null)s.italic=enabled(p.child("i"));
  if(p.child("u")!=null)s.underline=enabled(p.child("u"));
  if(p.child("strike")!=null)s.strike=enabled(p.child("strike"));
  if(p.child("color")!=null)s.fg=rgb(value(p.child("color"),"val"));
  if(p.child("shd")!=null){String bg=rgb(value(p.child("shd"),"fill"));if(bg!=null)s.bg=bg;}
  if(p.child("highlight")!=null)s.bg=highlight(value(p.child("highlight"),"val"));
  Node fonts=p.child("rFonts");if(fonts!=null){String v=fonts.attr("ascii");if(v==null)v=fonts.attr("hAnsi");if(v!=null)s.font=v;}
 }
 static void wordStyle(Style s,String id,Map<String,Node> styles,int depth){
  if(id==null||depth>12)return;
  Node st=styles.get(id);if(st==null)return;
  wordStyle(s,value(st.child("basedOn"),"val"),styles,depth+1);wordProps(s,st.child("rPr"));
 }
 static String symbol(String font,String code){
  if(code==null)return "";
  try{
   int c=Integer.parseInt(code,16);
   if(font!=null&&font.toLowerCase(Locale.ROOT).startsWith("wingdings")){
    if(c==0xf0fc||c==0xfc)return "\u2713";if(c==0xf0fe||c==0xfe)return "\u2611";if(c==0xf0a8||c==0xa8)return "\u2610";
   }
   if(Character.isValidCodePoint(c)&&!Character.isISOControl(c))return new String(Character.toChars(c));
  }catch(Exception ignored){}
  return "";
 }
 static String wordText(String text,String font){
  if(font==null||!font.toLowerCase(Locale.ROOT).startsWith("wingdings"))return text;
  return text.replace('\uf0fc','\u2713').replace('\uf0fe','\u2611').replace('\uf0a8','\u2610').replace('\u00fc','\u2713').replace('\u00fe','\u2611').replace('\u00a8','\u2610');
 }
 static void wordWalk(Node n,Style inherited,Map<String,Node> styles,Rich out){
  if("pPr".equals(n.tag)||"rPr".equals(n.tag)||"del".equals(n.tag)||"instrText".equals(n.tag)||"delText".equals(n.tag))return;
  Style s=inherited;
  if("r".equals(n.tag)){
   s=inherited.copy();Node props=n.child("rPr");if(props!=null){wordStyle(s,value(props.child("rStyle"),"val"),styles,0);wordProps(s,props);}
  }
  if("t".equals(n.tag)){out.append(wordText(n.text(),s.font),s);return;}
  if("tab".equals(n.tag)){out.append("\t",s);return;}
  if("br".equals(n.tag)||"cr".equals(n.tag)){out.append("\n",s);return;}
  if("sym".equals(n.tag)){out.append(symbol(n.attr("font"),n.attr("char")),s);return;}
  for(Node c:n.children)wordWalk(c,s,styles,out);
 }
 static void readWord(Map<String,byte[]> entries,String name,List<DocumentReader.Passage> out)throws Exception{
  byte[] bytes=entries.get("word/document.xml");if(bytes==null)throw new IOException("Некорректный DOCX");
  Map<String,Node> styles=new HashMap<>();Node st=root(entries.get("word/styles.xml"));
  Style defaults=new Style();
  if(st!=null){
   for(Node s:st.children("style")){String id=s.attr("styleId");if(id!=null)styles.put(id,s);}
   Node dd=st.child("docDefaults");if(dd!=null&&dd.child("rPrDefault")!=null)wordProps(defaults,dd.child("rPrDefault").child("rPr"));
  }
  XmlPullParser p=DocumentReader.parser(bytes);int n=0;
  for(int e=p.getEventType();e!=XmlPullParser.END_DOCUMENT;e=p.nextToken()){
   if(e==XmlPullParser.DOCDECL)throw new IOException("DTD не поддерживается");
   if(e!=XmlPullParser.START_TAG||!"p".equals(p.getName()))continue;
   Node para=node(p,0);Style base=defaults.copy();Node props=para.child("pPr");
   if(props!=null){wordStyle(base,value(props.child("pStyle"),"val"),styles,0);Node shd=props.child("shd");if(shd!=null){String bg=rgb(shd.attr("fill"));if(bg!=null)base.bg=bg;}}
   Rich rich=new Rich();for(Node c:para.children)wordWalk(c,base,styles,rich);
   DocumentReader.addRich(out,name,"Абзац "+(++n),rich.text.toString(),rich.html.toString());
  }
 }
 static final String[] INDEXED={"#000000","#FFFFFF","#FF0000","#00FF00","#0000FF","#FFFF00","#FF00FF","#00FFFF","#000000","#FFFFFF","#FF0000","#00FF00","#0000FF","#FFFF00","#FF00FF","#00FFFF","#800000","#008000","#000080","#808000","#800080","#008080","#C0C0C0","#808080"};
 static String excelColor(Node n,List<String> palette){
  if(n==null)return null;
  String c=rgb(n.attr("rgb"));if(c!=null)return c;
  try{int i=Integer.parseInt(n.attr("indexed"));if(i>=0&&i<palette.size())return palette.get(i);if(i>=0&&i<INDEXED.length)return INDEXED[i];}catch(Exception ignored){}
  return null;
 }
 static void excelProps(Style s,Node props,List<String> palette){
  if(props==null)return;
  if(props.child("b")!=null)s.bold=enabled(props.child("b"));if(props.child("i")!=null)s.italic=enabled(props.child("i"));if(props.child("u")!=null)s.underline=enabled(props.child("u"));if(props.child("strike")!=null)s.strike=enabled(props.child("strike"));
  String c=excelColor(props.child("color"),palette);if(c!=null)s.fg=c;
 }
 static final class ExcelStyles {
  final List<String> palette=new ArrayList<>();
  final List<Style> cells=new ArrayList<>();
  ExcelStyles(Node styles){
   if(styles==null)return;
   Node colors=styles.child("colors");if(colors!=null&&colors.child("indexedColors")!=null)for(Node n:colors.child("indexedColors").children("rgbColor"))palette.add(rgb(n.attr("rgb")));
   List<Node> fonts=styles.child("fonts")==null?Collections.emptyList():styles.child("fonts").children("font");
   List<Node> fills=styles.child("fills")==null?Collections.emptyList():styles.child("fills").children("fill");
   Node xfs=styles.child("cellXfs");if(xfs==null)return;
   for(Node xf:xfs.children("xf")){
    Style s=new Style();Node font=at(fonts,xf.attr("fontId"));excelProps(s,font,palette);
    Node fill=at(fills,xf.attr("fillId"));Node pattern=fill==null?null:fill.child("patternFill");
    if(pattern!=null&&"solid".equals(pattern.attr("patternType")))s.bg=excelColor(pattern.child("fgColor"),palette);
    cells.add(s);
   }
  }
  Style get(String index){Style s=at(cells,index==null?"0":index);return s==null?new Style():s;}
 }
 static <T> T at(List<T> list,String index){try{int n=Integer.parseInt(index);return n>=0&&n<list.size()?list.get(n):null;}catch(Exception e){return null;}}
 static Rich excelString(Node n,Style base,List<String> palette){
  Rich out=new Rich();if(n==null)return out;
  for(Node child:n.children){
   if("t".equals(child.tag))out.append(child.text(),base);
   else if("r".equals(child.tag)){Style s=base.copy();excelProps(s,child.child("rPr"),palette);for(Node t:child.children("t"))out.append(t.text(),s);}
  }
  return out;
 }
 static void readExcel(Map<String,byte[]> entries,String name,List<DocumentReader.Passage> out)throws Exception{
  ExcelStyles styles=new ExcelStyles(root(entries.get("xl/styles.xml")));
  List<Node> shared=new ArrayList<>();byte[] sharedBytes=entries.get("xl/sharedStrings.xml");
  if(sharedBytes!=null){
   XmlPullParser x=DocumentReader.parser(sharedBytes);
   for(int e=x.getEventType();e!=XmlPullParser.END_DOCUMENT;e=x.nextToken()){
    if(e==XmlPullParser.DOCDECL)throw new IOException("DTD не поддерживается");
    if(e==XmlPullParser.START_TAG&&"si".equals(x.getName()))shared.add(node(x,0));
   }
  }
  for(String path:entries.keySet()){
   if(!path.startsWith("xl/worksheets/"))continue;
   XmlPullParser p=DocumentReader.parser(entries.get(path));int rowCounter=0;
   for(int e=p.getEventType();e!=XmlPullParser.END_DOCUMENT;e=p.nextToken()){
    if(e==XmlPullParser.DOCDECL)throw new IOException("DTD не поддерживается");
    if(e!=XmlPullParser.START_TAG||!"row".equals(p.getName()))continue;
    Node row=node(p,0);rowCounter++;String number=row.attr("r");if(number==null)number=Integer.toString(rowCounter);
    Rich result=new Rich();
    for(Node cell:row.children("c")){
     Style s=styles.get(cell.attr("s"));String type=cell.attr("t");Node v=cell.child("v");String text=v==null?"":v.text();
     Rich value=new Rich();
     if("s".equals(type))value=excelString(at(shared,text),s,styles.palette);
     else if("inlineStr".equals(type))value=excelString(cell.child("is"),s,styles.palette);
     else if("b".equals(type))value.append("1".equals(text)?"TRUE":"FALSE",s);
     else value.append(text,s);
     if(value.text.length()==0)continue;
     if(result.text.length()>0){result.text.append(" | ");result.html.append("&nbsp; | &nbsp;");}
     result.text.append(value.text);result.html.append(value.html);
    }
    DocumentReader.addRich(out,name,path.substring(14,path.length()-4)+" · Строка "+number,result.text.toString(),result.html.toString());
   }
  }
 }
}
