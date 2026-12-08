package com.bloodsky.voicesearch;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.text.TextUtils;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class ExamBank {
 static final String ACTIVE="Эталон · актуальные категории";
 static final String ARCHIVE="Эталон · архив и без категории";
 static boolean isBank(String file){return ACTIVE.equals(file)||ARCHIVE.equals(file);}
 static int priority(String file){return ACTIVE.equals(file)?0:ARCHIVE.equals(file)?2:1;}
 static File images(Context c){return new File(c.getFilesDir(),"exam-images");}
 static File image(Context c,String location){
  if(!location.matches("Вопрос № [0-9]+"))return null;
  return new File(images(c),location.substring("Вопрос № ".length())+".png");
 }
 static void clear(Context c){File[] files=images(c).listFiles();if(files!=null)for(File f:files)f.delete();}
 static String esc(String s){return TextUtils.htmlEncode(s==null?"":s).replace("\r\n","\n").replace("\n","<br>");}
 static String val(Cursor c,int i){return c.isNull(i)?"":c.getString(i);}
 static void extract(ZipFile zip,ZipEntry entry,File file,int max)throws IOException{
  if(entry==null||entry.isDirectory())throw new IOException("Не найдена база electro_db.db");
  try(InputStream in=zip.getInputStream(entry);OutputStream out=new FileOutputStream(file)){DocumentReader.copy(in,out,max);}
 }
 static File localBank(Context c){return new File(c.getFilesDir(),"exam-bank-update.zip");}
 static boolean bundled(Context c){
  try(InputStream ignored=c.getAssets().open("exam-bank.zip")){return true;}catch(IOException e){return false;}
 }
 static List<DocumentReader.Passage> readBundled(Context c)throws Exception{
  File tmp=File.createTempFile("embedded-bank-",".zip",c.getCacheDir());
  try{
   try(InputStream in=c.getAssets().open("exam-bank.zip");OutputStream out=new FileOutputStream(tmp)){DocumentReader.copy(in,out,64*1024*1024);}
   return read(c,Uri.fromFile(tmp));
  }finally{tmp.delete();}
 }
 static List<DocumentReader.Passage> read(Context c,Uri uri)throws Exception{return read(c,uri,images(c));}
 static List<DocumentReader.Passage> read(Context c,Uri uri,File outputImages)throws Exception{
  File apk=File.createTempFile("exam-",".apk",c.getCacheDir());
  File database=File.createTempFile("exam-",".db",c.getCacheDir());
  try{
   OcrReader.copyUri(c,uri,apk);
   try(ZipFile zip=new ZipFile(apk)){
    extract(zip,zip.getEntry("assets/electro_db.db"),database,64*1024*1024);
    ArrayList<DocumentReader.Passage> out=new ArrayList<>();
    HashMap<Long,List<String>> variants=new HashMap<>();
    HashMap<Long,String> fallback=new HashMap<>();
    try(SQLiteDatabase db=SQLiteDatabase.openDatabase(database.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS)){
     String date="";
     try(Cursor row=db.rawQuery("SELECT NAME FROM BLOCKS ORDER BY _ID DESC LIMIT 1",null)){if(row.moveToFirst())date=val(row,0);}
     try(Cursor row=db.rawQuery("SELECT fk_QUESTIONS_ID,NUM,NAME,IS_TRUE FROM ANSWERS ORDER BY fk_QUESTIONS_ID,NUM,_ID",null)){
      while(row.moveToNext()){
       if(Thread.currentThread().isInterrupted())throw new IOException("Импорт прерван");
       long id=row.getLong(0);String text=val(row,2);boolean correct=row.getInt(3)==1;
       List<String> list=variants.get(id);if(list==null){list=new ArrayList<>();variants.put(id,list);fallback.put(id,text);}
       String answer=esc(val(row,1))+". "+esc(text);
       list.add(correct?"<font color=\"#14652A\"><b>✓ "+answer+"</b></font>":answer);
      }
     }
     String sql="SELECT q._ID,q.NAME,CAST(q.DATA AS TEXT),"+
       "EXISTS(SELECT 1 FROM CATEGORIES_QUESTION x JOIN CATEGORIES cat ON cat._ID=x.fk_CATEGORIES_ID WHERE x.fk_QUESTIONS_ID=q._ID AND cat.IS_ACTUAL=1),"+
       "n.NAME,n.DATA,l.SMALL_NAME "+
       "FROM QUESTIONS q LEFT JOIN NOTES n ON n._ID=q.fk_NOTES_ID LEFT JOIN LINKS l ON l._ID=n.fk_LINKS_ID ORDER BY 4 DESC,q._ID";
     // Precompute active IDs in one pass instead of a correlated full-table scan.
     HashSet<Long> active=new HashSet<>();
     try(Cursor row=db.rawQuery("SELECT DISTINCT x.fk_QUESTIONS_ID FROM CATEGORIES_QUESTION x JOIN CATEGORIES cat ON cat._ID=x.fk_CATEGORIES_ID WHERE cat.IS_ACTUAL=1",null)){while(row.moveToNext())active.add(row.getLong(0));}
     sql="SELECT q._ID,q.NAME,CAST(q.DATA AS TEXT),n.NAME,n.DATA,l.SMALL_NAME FROM QUESTIONS q LEFT JOIN NOTES n ON n._ID=q.fk_NOTES_ID LEFT JOIN LINKS l ON l._ID=n.fk_LINKS_ID ORDER BY q._ID";
     try(Cursor row=db.rawQuery(sql,null)){
      while(row.moveToNext()){
       if(Thread.currentThread().isInterrupted())throw new IOException("Импорт прерван");
       long id=row.getLong(0);String question=val(row,1),picture=val(row,2);
       boolean actual=active.contains(id);List<String> answers=variants.get(id);
       if(answers==null||answers.isEmpty())throw new IOException("Нет вариантов ответа для вопроса "+id);
       String searchable=question.trim().isEmpty()?fallback.get(id):question;
       StringBuilder html=new StringBuilder("<font color=\"#555555\">База: "+esc(date)+" · "+(actual?"актуальная категория по данным источника":"архив или без актуальной категории")+"</font><br><br>");
       if(question.trim().isEmpty())html.append("<font color=\"#B45309\"><b>В исходной базе поле вопроса пустое. Варианты сохранены без исправлений.</b></font>");
       else html.append("<b>").append(esc(question)).append("</b>");
       html.append("<br><br>");
       for(String answer:answers)html.append(answer).append("<br><br>");
       String note=val(row,3),detail=val(row,4),law=val(row,5);
       if(!note.isEmpty()||!detail.isEmpty()||!law.isEmpty())html.append("<font color=\"#555555\">Источник в базе: ").append(esc(law)).append(" ").append(esc(note)).append(" ").append(esc(detail)).append("</font><br>");
       html.append("<font color=\"#555555\">✓ — ответ, отмеченный в исходной базе, не независимая проверка.</font>");
       String location="Вопрос № "+id;
       if(picture.matches("[0-9]+")){
        ZipEntry entry=zip.getEntry("assets/img/"+picture+".png");
        if(entry!=null){
         File dir=outputImages;if(!dir.exists()&&!dir.mkdirs())throw new IOException("Не удалось создать папку изображений");
         File tmp=File.createTempFile("question-",".png",dir);
         try{extract(zip,entry,tmp,8*1024*1024);if(!tmp.renameTo(new File(dir,id+".png")))throw new IOException("Не удалось сохранить рисунок");}finally{tmp.delete();}
        }else html.append("<br>Изображение указано в базе, но не найдено в APK.");
       }
       out.add(new DocumentReader.Passage(actual?ACTIVE:ARCHIVE,location,searchable,html.toString()));
      }
     }
    }
    if(out.isEmpty())throw new IOException("База вопросов пуста");
    out.sort((a,b)->Integer.compare(priority(a.file),priority(b.file)));
    return out;
   }
  }finally{apk.delete();database.delete();}
 }
}
