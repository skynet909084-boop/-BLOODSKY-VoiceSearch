package com.bloodsky.voicesearch;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class BackupStore {
    private static final String[] DATA={"passages.json","original-pdfs","original-images","exam-bank-update.zip"};
    private static final String[] FLAGS={"history_enabled","protect_speech","focus_mode"};
    private static final long TOTAL=1024L*1024*1024;
    private static final long MAX_FILE=512L*1024*1024;
    static boolean allowed(String name) {
        return name.equals("complete.json") || name.equals("settings.json") || name.equals("passages.json") ||
            name.equals("exam-bank-update.zip") ||
            name.matches("original-pdfs/[0-9a-f]{64}\\.pdf") ||
            name.matches("original-images/[0-9a-f]{64}\\.pdf\\.img");
    }
    static long limit(String name) {
        if(name.equals("complete.json"))return 1024;
        if(name.equals("settings.json"))return 4L*1024*1024;
        if(name.equals("passages.json"))return 128L*1024*1024;
        if(name.equals("exam-bank-update.zip"))return 64L*1024*1024;
        return MAX_FILE;
    }
    static JSONObject settings(SharedPreferences prefs)throws Exception {
        JSONObject s=new JSONObject().put("format",1).put("mode",prefs.getInt("mode",0))
            .put("disabled",new JSONArray(prefs.getStringSet("disabled",Collections.emptySet())))
            .put("history",new JSONArray(prefs.getString("history","[]")));
        for(String flag:FLAGS)s.put(flag,prefs.getBoolean(flag,!flag.equals("focus_mode")));
        return s;
    }
    static void validateSettings(JSONObject s)throws Exception {
        if(s.getInt("format")!=1)throw new IOException("Неподдерживаемый формат копии");
        int mode=s.getInt("mode");if(mode<0||mode>2)throw new IOException("Некорректный режим");
        for(String flag:FLAGS)s.getBoolean(flag);
        JSONArray disabled=s.getJSONArray("disabled"),history=s.getJSONArray("history");
        if(disabled.length()>10000||history.length()>100)throw new IOException("Некорректные настройки");
        for(int i=0;i<disabled.length();i++)disabled.getString(i);
        for(int i=0;i<history.length();i++){JSONObject h=history.getJSONObject(i);h.getString("q");h.getString("source");h.getLong("time");}
    }
    static void applySettings(SharedPreferences prefs,JSONObject s)throws Exception {
        HashSet<String> disabled=new HashSet<>();JSONArray d=s.getJSONArray("disabled");
        for(int i=0;i<d.length();i++)disabled.add(d.getString(i));
        SharedPreferences.Editor e=prefs.edit().putInt("mode",s.getInt("mode"))
            .putStringSet("disabled",disabled).putString("history",s.getJSONArray("history").toString());
        for(String flag:FLAGS)e.putBoolean(flag,s.getBoolean(flag));
        if(!e.commit())throw new IOException("Не удалось сохранить настройки");
    }
    static long transfer(InputStream in,OutputStream out,long max)throws IOException {
        byte[] buffer=new byte[65536];long count=0;int n;
        while((n=in.read(buffer))!=-1){count+=n;if(count>max)throw new IOException("Превышен допустимый размер копии");out.write(buffer,0,n);}
        return count;
    }
    static void add(ZipOutputStream zip,File file,String name,long[] total,Set<String> names)throws IOException {
        if(!allowed(name)||!file.isFile())return;
        zip.putNextEntry(new ZipEntry(name));
        try(InputStream in=new FileInputStream(file)){total[0]+=transfer(in,zip,Math.min(limit(name),TOTAL-total[0]));}
        zip.closeEntry();names.add(name);
    }
    static void exportBackup(Context c,Uri uri,JSONObject settings)throws Exception {
        byte[] meta=settings.toString().getBytes("UTF-8");
        if(meta.length>limit("settings.json"))throw new IOException("Слишком большие настройки");
        long[] total={meta.length};Set<String> names=new HashSet<>();names.add("settings.json");
        try(OutputStream raw=c.getContentResolver().openOutputStream(uri,"wt")){
            if(raw==null)throw new IOException("Файл недоступен");
            try(ZipOutputStream zip=new ZipOutputStream(raw)){
                zip.putNextEntry(new ZipEntry("settings.json"));zip.write(meta);zip.closeEntry();
                for(String name:DATA){
                    File file=new File(c.getFilesDir(),name);
                    if(file.isDirectory()){
                        File[] children=file.listFiles();if(children==null)throw new IOException("Не удалось прочитать "+name);
                        for(File child:children)add(zip,child,name+"/"+child.getName(),total,names);
                    }else add(zip,file,name,total,names);
                }
                byte[] complete=new JSONObject().put("entries",names.size()).put("bytes",total[0]).toString().getBytes("UTF-8");
                zip.putNextEntry(new ZipEntry("complete.json"));zip.write(complete);zip.closeEntry();
            }
        }
    }
    static String read(File file,int max)throws Exception {
        try(InputStream in=new FileInputStream(file);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            transfer(in,out,max);return out.toString("UTF-8");
        }
    }
    static void delete(File f){
        File[] children=f.listFiles();if(children!=null)for(File child:children)delete(child);f.delete();
    }
    static void move(File from,File to)throws IOException {
        if(!from.renameTo(to))throw new IOException("Не удалось переместить "+from.getName());
    }
    static void restore(Context c,Uri uri,SharedPreferences prefs)throws Exception {
        File root=c.getFilesDir();
        File stage=File.createTempFile("restore-",".stage",root);
        if(!stage.delete()||!stage.mkdir())throw new IOException("Не удалось подготовить восстановление");
        File incoming=new File(stage,"incoming"),previous=new File(stage,"previous");
        boolean keepPrevious=false;
        try{
            if(!incoming.mkdir()||!previous.mkdir())throw new IOException("Нет места для восстановления");
            Set<String> seen=new HashSet<>();long total=0;boolean completed=false;
            try(InputStream raw=c.getContentResolver().openInputStream(uri)){
                if(raw==null)throw new IOException("Копия недоступна");
                try(ZipInputStream zip=new ZipInputStream(raw)){
                    ZipEntry entry;
                    while((entry=zip.getNextEntry())!=null){
                        String name=entry.getName();
                        if(completed||entry.isDirectory()||!allowed(name)||!seen.add(name)||seen.size()>10003)
                            throw new IOException("Недопустимый элемент архива: "+name);
                        File dest=new File(incoming,name),parent=dest.getParentFile();
                        if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Не удалось создать папку");
                        if(name.equals("complete.json")){
                            try(OutputStream out=new FileOutputStream(dest)){transfer(zip,out,limit(name));}
                            completed=true;
                        }else try(OutputStream out=new FileOutputStream(dest)){total+=transfer(zip,out,Math.min(limit(name),TOTAL-total));}
                        zip.closeEntry();
                    }
                }
            }
            if(!completed)throw new IOException("Резервная копия не завершена");
            JSONObject footer=new JSONObject(read(new File(incoming,"complete.json"),1024));
            if(footer.getInt("entries")!=seen.size()-1||footer.getLong("bytes")!=total)throw new IOException("Резервная копия неполная");
            JSONObject s=new JSONObject(read(new File(incoming,"settings.json"),4*1024*1024));validateSettings(s);
            File passages=new File(incoming,"passages.json");
            if(passages.exists()){
                JSONArray a=new JSONArray(read(passages,128*1024*1024));
                for(int i=0;i<a.length();i++){
                    JSONArray p=a.getJSONArray(i);
                    if(p.length()<3||p.length()>4)throw new IOException("Некорректная запись документа");
                    for(int j=0;j<p.length();j++)p.getString(j);
                }
            }
            File bank=new File(incoming,"exam-bank-update.zip");
            if(bank.isFile()){
                File validation=new File(stage,"validation");
                if(!validation.mkdir()||ExamBank.read(c,Uri.fromFile(bank),validation).size()<100)throw new IOException("Некорректное обновление эталона");
                delete(validation);
            }
            JSONObject oldSettings=settings(prefs);
            List<String> moved=new ArrayList<>(),installed=new ArrayList<>();
            try{
                for(String name:DATA){
                    File old=new File(root,name),next=new File(incoming,name);
                    if(old.exists()){move(old,new File(previous,name));moved.add(name);}
                    if(next.exists()){move(next,old);installed.add(name);}
                }
                applySettings(prefs,s);
            }catch(Exception failure){
                for(String name:installed)delete(new File(root,name));
                for(String name:moved){try{move(new File(previous,name),new File(root,name));}catch(Exception rollback){keepPrevious=true;failure.addSuppressed(rollback);}}
                try{applySettings(prefs,oldSettings);}catch(Exception rollback){failure.addSuppressed(rollback);}
                if(keepPrevious)throw new IOException("Не удалось полностью отменить восстановление; прежние файлы сохранены в "+stage.getName(),failure);
                throw failure;
            }
        }finally{if(!keepPrevious)delete(stage);}
    }
}
