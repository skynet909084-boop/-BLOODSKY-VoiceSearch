package com.bloodsky.voicesearch;

import android.content.Context;
import android.net.Uri;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.*;
import java.util.*;

final class OcrReader {
 static boolean isImage(String name){return name.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp)$");}
 static File imageFile(Context c,String name){return new File(new File(c.getFilesDir(),"original-images"),PdfPreview.source(c,name).getName()+".img");}
 static void clearImages(Context c){File[] files=new File(c.getFilesDir(),"original-images").listFiles();if(files!=null)for(File f:files)f.delete();}
 static void copyUri(Context c,Uri uri,File target)throws IOException{
  try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(target)){
   if(in==null)throw new IOException("Файл недоступен");
   byte[] b=new byte[65536];int n;long total=0;while((n=in.read(b))!=-1){total+=n;if(total>512L*1024*1024)throw new IOException("Файл превышает 512 МБ");out.write(b,0,n);}
  }
 }
 static void storeImage(Context c,Uri uri,String name)throws IOException{
  File target=imageFile(c,name),dir=target.getParentFile();
  if(!dir.exists()&&!dir.mkdirs())throw new IOException("Не удалось создать папку");
  File tmp=File.createTempFile("image-",".tmp",dir);try{copyUri(c,uri,tmp);if(!tmp.renameTo(target))throw new IOException("Не удалось сохранить изображение");}finally{tmp.delete();}
 }
 static TessBaseAPI open(Context c)throws IOException{
  File root=new File(c.getFilesDir(),"ocr-v1"),dir=new File(root,"tessdata");
  if(!dir.exists()&&!dir.mkdirs())throw new IOException("Не удалось подготовить OCR");
  for(String lang:new String[]{"rus","eng"}){
   File target=new File(dir,lang+".traineddata");
   if(!target.isFile()||target.length()<100000){
    File tmp=File.createTempFile("ocr-",".tmp",dir);
    try{try(InputStream in=c.getAssets().open("tessdata/"+lang+".traineddata");OutputStream out=new FileOutputStream(tmp)){DocumentReader.copy(in,out,32*1024*1024);}if(!tmp.renameTo(target))throw new IOException("Не удалось сохранить модель");}finally{tmp.delete();}
   }
  }
  TessBaseAPI api=new TessBaseAPI();
  if(!api.init(root.getAbsolutePath(),"rus+eng")){api.recycle();throw new IOException("Не удалось запустить OCR");}
  return api;
 }
 static Bitmap decode(File file,int max)throws IOException{
  BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
  if(bounds.outWidth<=0||bounds.outHeight<=0)throw new IOException("Некорректное изображение");
  int sample=1;while(Math.max(bounds.outWidth,bounds.outHeight)/sample>max)sample*=2;
  BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=sample;options.inPreferredConfig=Bitmap.Config.ARGB_8888;
  Bitmap bitmap=BitmapFactory.decodeFile(file.getAbsolutePath(),options);if(bitmap==null)throw new IOException("Не удалось прочитать изображение");
  return bitmap;
 }
 static String readImage(Context c,Uri uri)throws IOException{
  File tmp=File.createTempFile("ocr-image-",".tmp",c.getCacheDir());
  try{copyUri(c,uri,tmp);Bitmap bitmap=decode(tmp,3000);try{TessBaseAPI api=open(c);try{api.setImage(bitmap);String text=api.getUTF8Text();return text==null?"":text;}finally{api.recycle();}}finally{bitmap.recycle();}}finally{tmp.delete();}
 }
 static void readPdf(Context c,Uri uri,String name,List<Integer> pages,List<DocumentReader.Passage> result)throws IOException{
  File tmp=File.createTempFile("ocr-pdf-",".pdf",c.getCacheDir());
  try{
   copyUri(c,uri,tmp);
   try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(tmp,ParcelFileDescriptor.MODE_READ_ONLY);PdfRenderer renderer=new PdfRenderer(fd)){
    TessBaseAPI api=open(c);
    try{
     for(int number:pages){
      if(Thread.currentThread().isInterrupted())throw new IOException("Импорт прерван");
      if(number<1||number>renderer.getPageCount())continue;
      try(PdfRenderer.Page page=renderer.openPage(number-1)){
       float scale=Math.min(3000f/Math.max(page.getWidth(),page.getHeight()),3.5f);
       int w=Math.max(1,Math.round(page.getWidth()*scale)),h=Math.max(1,Math.round(page.getHeight()*scale));
       Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);
       try{page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);api.setImage(bitmap);String text=api.getUTF8Text();if(text!=null)DocumentReader.add(result,name,"Страница "+number,text);}finally{bitmap.recycle();}
      }
     }
    }finally{api.recycle();}
   }
  }finally{tmp.delete();}
 }
}
