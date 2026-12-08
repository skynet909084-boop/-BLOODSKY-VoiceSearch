package com.bloodsky.voicesearch;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.view.*;
import android.widget.*;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

public class MainActivity extends Activity implements RecognitionListener {
 final ExecutorService io=Executors.newSingleThreadExecutor();
 final ExecutorService searchWorker=Executors.newSingleThreadExecutor();
 final ExecutorService previewWorker=Executors.newSingleThreadExecutor();
 volatile int previewEpoch=0;
 final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
 List<DocumentReader.Passage> passages=new ArrayList<>();
 List<DocumentReader.Passage> builtInBank=Collections.emptyList(); boolean bankReady=false;
 Model model; SpeechService speech; Recognizer recognizer;
 TextView status, docs, count; EditText query; LinearLayout results; Button mic,add,clear;
 boolean loading=true, importing=false, backupBusy=false; volatile boolean destroyed=false; volatile int generation=0;
 SearchEngine.Index cachedIndex; List<DocumentReader.Passage> indexedSnapshot; LinearLayout controls,heading; boolean focusMode=false; Button focus,menu; android.content.SharedPreferences prefs; Set<String> disabled=new HashSet<>(); List<DocumentReader.Passage> activeSnapshot,activeSource; Set<String> activeDisabled; boolean historyEnabled=true,protectSpeech=true,voiceInput=false; String renderedQuery="";
 Runnable pending; ScrollView scroll; android.webkit.WebView google; int mode=0; String lastWebQuery=""; DocumentReader.Passage displayed; boolean finalSpeech=false;
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 TextView label(String t,int size){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);return v;}
 Button button(String t){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setMinHeight(dp(38));b.setMinimumHeight(dp(38));return b;}
 @Override public void onCreate(Bundle b){
  super.onCreate(b);PDFBoxResourceLoader.init(getApplicationContext());prefs=getSharedPreferences("voice_settings",MODE_PRIVATE);disabled=new HashSet<>(prefs.getStringSet("disabled",Collections.emptySet()));historyEnabled=prefs.getBoolean("history_enabled",true);protectSpeech=prefs.getBoolean("protect_speech",true);mode=Math.max(0,Math.min(2,prefs.getInt("mode",0)));
  LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(8),dp(6),dp(8),dp(6));root.setBackgroundColor(Color.rgb(20,23,30));setContentView(root);
  heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);root.addView(heading);
  TextView title=label("BLOODSKY · VoiceSearch",19);title.setTextColor(Color.WHITE);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
  focus=button("⛶");focus.setContentDescription("Полноэкранный режим");heading.addView(focus,new LinearLayout.LayoutParams(dp(54),dp(40)));focus.setOnClickListener(v->setFocusMode(!focusMode));
  menu=button("⋮");menu.setContentDescription("Настройки");heading.addView(menu,new LinearLayout.LayoutParams(dp(42),dp(40)));menu.setOnClickListener(v->openMenu());
  status=label("Подготовка русской модели…",14);root.addView(status);
  controls=new LinearLayout(this);controls.setOrientation(1);root.addView(controls);
  LinearLayout buttons=new LinearLayout(this);add=button("+ Документы");clear=button("Файлы");
  buttons.addView(add,new LinearLayout.LayoutParams(0,-2,1));buttons.addView(clear,new LinearLayout.LayoutParams(0,-2,1));controls.addView(buttons);
  docs=label("Документы: 0",14);controls.addView(docs);docs.setMaxLines(1);docs.setOnClickListener(v->manageDocuments());
  Spinner modes=new Spinner(this);ArrayAdapter<String> modeAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"Документы · офлайн","Автоматический · документы + Google","Google · онлайн"});modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);modes.setAdapter(modeAdapter);controls.addView(modes);modes.setSelection(mode);
  mic=button("Начать прослушивание");mic.setEnabled(false);controls.addView(mic);
  query=new EditText(this);query.setSingleLine(false);query.setMaxLines(2);query.setTextSize(17);query.setPadding(dp(8),dp(6),dp(8),dp(6));query.setHint("Произнесите или введите фразу");root.addView(query);
  count=label("Результаты поиска",13);root.addView(count);
  scroll=new ScrollView(this);results=new LinearLayout(this);results.setOrientation(1);scroll.addView(results);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
  google=new android.webkit.WebView(this);google.setVisibility(View.GONE);root.addView(google,new LinearLayout.LayoutParams(-1,0,1));
  google.getSettings().setJavaScriptEnabled(true);google.getSettings().setDomStorageEnabled(true);google.getSettings().setAllowFileAccess(false);google.getSettings().setAllowContentAccess(false);google.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
  google.setWebViewClient(new android.webkit.WebViewClient(){@Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,android.webkit.WebResourceRequest request){return !"https".equalsIgnoreCase(request.getUrl().getScheme());}@Override public void onReceivedError(android.webkit.WebView view,android.webkit.WebResourceRequest request,android.webkit.WebResourceError error){if(request.isForMainFrame()&&google.getVisibility()==View.VISIBLE)count.setText("Google · ошибка подключения");}});
  modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> parent,View view,int position,long id){if(backupBusy||mode==position)return;mode=position;prefs.edit().putInt("mode",mode).apply();displayed=null;lastWebQuery="";hideGoogle();if(mode!=0)status.setText("Онлайн-режим · вопрос отправляется в Google");scheduleSearch();}public void onNothingSelected(AdapterView<?> parent){}});
  add.setOnClickListener(v->pick());clear.setOnClickListener(v->manageDocuments());mic.setOnClickListener(v->{if(speech!=null)stop();else start();});
  query.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int before,int c){scheduleSearch();}public void afterTextChanged(Editable e){}});
  add.setEnabled(false);clear.setEnabled(false);
  io.execute(()->{
   List<DocumentReader.Passage> saved=load();List<DocumentReader.Passage> bank=Collections.emptyList();String error=null;
   if(ExamBank.bundled(this)){
    try{if(ExamBank.localBank(this).isFile()){try{bank=ExamBank.read(this,Uri.fromFile(ExamBank.localBank(this)));}catch(Exception bad){bank=ExamBank.readBundled(this);error="Локальное обновление не читается. Загружена встроенная база.";}}else bank=ExamBank.readBundled(this);saved.removeIf(p->ExamBank.isBank(p.file));saved.addAll(bank);}
    catch(Exception e){error="Не удалось загрузить встроенную базу: "+e.getMessage();}
   }
   final List<DocumentReader.Passage> ready=bank;final String failure=error;
   runOnUiThread(()->{if(destroyed)return;builtInBank=ready;passages=saved;bankReady=true;setFocusMode(prefs.getBoolean("focus_mode",false));warmIndex();add.setEnabled(true);clear.setEnabled(true);refreshDocs();scheduleSearch();if(model!=null)mic.setEnabled(true);if(failure!=null)new AlertDialog.Builder(this).setTitle("Встроенная база").setMessage(failure).setPositiveButton("OK",null).show();});
  });
  StorageService.unpack(this,"model-ru","model",m->{if(destroyed){m.close();return;}model=m;loading=false;mic.setEnabled(bankReady&&!backupBusy);status.setText("Готово · распознавание офлайн");},e->{loading=false;status.setText("Ошибка модели: "+e.getMessage());});
 }
 List<DocumentReader.Passage> activePassages(){
  if(activeSource==passages&&activeDisabled!=null&&activeDisabled.equals(disabled)&&activeSnapshot!=null)return activeSnapshot;
  activeSource=passages;activeDisabled=new HashSet<>(disabled);
  if(disabled.isEmpty())activeSnapshot=passages;
  else{activeSnapshot=new ArrayList<>();for(DocumentReader.Passage p:passages)if(!disabled.contains(p.file))activeSnapshot.add(p);}
  return activeSnapshot;
 }
 void warmIndex(){
  final List<DocumentReader.Passage> snapshot=activePassages();
  searchWorker.execute(()->{if(!destroyed&&(indexedSnapshot!=snapshot||cachedIndex==null)){cachedIndex=new SearchEngine.Index(snapshot);indexedSnapshot=snapshot;}});
 }
 void openMenu(){
  String[] items={"Управление документами","История поиска","История: "+(historyEnabled?"включена":"выключена"),"Проверить обновления","О приложении","Защита от случайной речи: "+(protectSpeech?"вкл":"выкл"),"Обновить эталон из ZIP","Создать резервную копию","Восстановить резервную копию"};
  new AlertDialog.Builder(this).setTitle("BLOODSKY VoiceSearch").setItems(items,(d,i)->{
   if(i==0)manageDocuments();else if(i==1)showHistory();else if(i==2){historyEnabled=!historyEnabled;prefs.edit().putBoolean("history_enabled",historyEnabled).apply();Toast.makeText(this,historyEnabled?"История включена":"История выключена",Toast.LENGTH_SHORT).show();}
   else if(i==3)checkUpdates();else if(i==5){protectSpeech=!protectSpeech;prefs.edit().putBoolean("protect_speech",protectSpeech).apply();}else if(i==6)pickBank();else if(i==7)pickBackup(false);else if(i==8)pickBackup(true);else new AlertDialog.Builder(this).setTitle("Версия "+currentVersion()).setMessage("Автономный голосовой поиск Vosk. OCR Tesseract (русский + английский). Документы и история хранятся на устройстве. Google получает только запрос в онлайн-режимах.").setPositiveButton("OK",null).show();
  }).show();
 }
 void pickBackup(boolean restore){
  if(importing||!bankReady)return;
  if(restore){
   new AlertDialog.Builder(this).setTitle("Восстановить резервную копию?").setMessage("Текущие загруженные документы, история, настройки и локальное обновление эталона будут заменены. Сначала сохраните копию текущих данных. Встроенный эталон останется в APK.").setNegativeButton("Отмена",null).setPositiveButton("Выбрать копию",(d,w)->{
    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,13);
   }).show();
  }else{
   new AlertDialog.Builder(this).setTitle("Резервная копия").setMessage("ZIP содержит личные документы и историю без шифрования. Сохраните его в безопасном месте вне приложения. Встроенную базу и модели повторно копировать не нужно.").setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(d,w)->{
    Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("application/zip");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"BLOODSKY-VoiceSearch-backup.zip");startActivityForResult(i,12);
   }).show();
  }
 }
 void backupOperation(Uri uri,boolean restore){
  if(importing||!bankReady)return;
  if(speech!=null)stop();
  generation++;previewEpoch++;if(pending!=null)handler.removeCallbacks(pending);
  importing=true;backupBusy=true;add.setEnabled(false);clear.setEnabled(false);menu.setEnabled(false);query.setEnabled(false);mic.setEnabled(false);focus.setEnabled(false);
  docs.setText(restore?"Проверка резервной копии…":"Создание резервной копии…");
  io.execute(()->{
   String error=null;
   try{if(restore)BackupStore.restore(this,uri,prefs);else BackupStore.exportBackup(this,uri,BackupStore.settings(prefs));}
   catch(Exception e){error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
   final String failure=error;
   runOnUiThread(()->{
    if(destroyed)return;
    if(restore&&failure==null){Toast.makeText(this,"Копия восстановлена",Toast.LENGTH_LONG).show();recreate();return;}
    importing=false;backupBusy=false;add.setEnabled(true);clear.setEnabled(true);menu.setEnabled(true);query.setEnabled(true);mic.setEnabled(model!=null);focus.setEnabled(true);refreshDocs();scheduleSearch();
    new AlertDialog.Builder(this).setTitle(failure==null?"Копия сохранена":"Ошибка резервного копирования").setMessage(failure==null?"Сохраните ZIP вне приложения для переноса на другой телефон.":failure).setPositiveButton("OK",null).show();
   });
  });
 }
 void pickBank(){
  if(importing||!bankReady)return;
  new AlertDialog.Builder(this).setTitle("Обновить эталонную базу").setMessage("Выберите совместимый ZIP с assets/electro_db.db. Проверяется структура, но не актуальность нормативов. Встроенная база останется в APK.").setPositiveButton("Выбрать",(d,w)->{
   Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);intent.setType("*/*");intent.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(intent,11);
  }).setNegativeButton("Отмена",null).show();
 }
 void deleteTree(File dir){File[] files=dir.listFiles();if(files!=null)for(File file:files)deleteTree(file);dir.delete();}
 void updateBank(Uri uri){
  if(importing||!bankReady)return;
  importing=true;add.setEnabled(false);clear.setEnabled(false);docs.setText("Проверка эталонной базы…");
  io.execute(()->{
   File staged=null,stageImages=new File(getFilesDir(),"exam-images-new"),oldImages=new File(getFilesDir(),"exam-images-old"),images=ExamBank.images(this);
   boolean moved=false,installed=false;
   try{
    staged=File.createTempFile("exam-update-",".zip",getFilesDir());OcrReader.copyUri(this,uri,staged);
    deleteTree(stageImages);if(!stageImages.mkdirs())throw new IOException("Папка изображений недоступна");
    List<DocumentReader.Passage> next=ExamBank.read(this,Uri.fromFile(staged),stageImages);
    if(next.size()<100)throw new IOException("Слишком мало вопросов для эталонной базы");
    deleteTree(oldImages);
    if(images.exists()){if(!images.renameTo(oldImages))throw new IOException("Не удалось сохранить прежние изображения");moved=true;}
    if(!stageImages.renameTo(images))throw new IOException("Не удалось установить изображения");
    installed=true;
    if(!staged.renameTo(ExamBank.localBank(this)))throw new IOException("Не удалось сохранить обновление");
    deleteTree(oldImages);
    runOnUiThread(()->{
     if(destroyed)return;ArrayList<DocumentReader.Passage> all=new ArrayList<>(passages);all.removeIf(p->ExamBank.isBank(p.file));all.addAll(next);builtInBank=next;passages=all;importing=false;add.setEnabled(true);clear.setEnabled(true);refreshDocs();displayed=null;warmIndex();scheduleSearch();Toast.makeText(this,"База обновлена: "+next.size()+" вопросов",Toast.LENGTH_LONG).show();
    });
   }catch(Exception ex){
    if(installed)deleteTree(images);if(moved)oldImages.renameTo(images);
    runOnUiThread(()->{if(destroyed)return;importing=false;add.setEnabled(true);clear.setEnabled(true);refreshDocs();new AlertDialog.Builder(this).setTitle("База не обновлена").setMessage(ex.getMessage()).setPositiveButton("OK",null).show();});
   }finally{if(staged!=null)staged.delete();deleteTree(stageImages);}
  });
 }
 void manageDocuments(){
  if(importing){Toast.makeText(this,"Идёт импорт",Toast.LENGTH_SHORT).show();return;}
  LinkedHashSet<String> unique=new LinkedHashSet<>();for(DocumentReader.Passage p:passages)unique.add(p.file);
  String[] files=unique.toArray(new String[0]);if(files.length==0){new AlertDialog.Builder(this).setTitle("Документов нет").setPositiveButton("Добавить",(d,w)->pick()).setNegativeButton("Закрыть",null).show();return;}
  boolean[] checked=new boolean[files.length];for(int i=0;i<files.length;i++)checked[i]=!disabled.contains(files[i]);
  new AlertDialog.Builder(this).setTitle("Документы в поиске").setMultiChoiceItems(files,checked,(d,i,on)->checked[i]=on)
   .setPositiveButton("Сохранить",(d,w)->{disabled.clear();for(int i=0;i<files.length;i++)if(!checked[i])disabled.add(files[i]);prefs.edit().putStringSet("disabled",new HashSet<>(disabled)).apply();refreshDocs();displayed=null;scheduleSearch();})
   .setNegativeButton("Закрыть",null).setNeutralButton("Удалить…",(d,w)->chooseDelete(files)).show();
 }
 void chooseDelete(String[] files){
  new AlertDialog.Builder(this).setTitle("Удалить из локальной базы").setItems(files,(d,i)->new AlertDialog.Builder(this).setTitle("Удалить "+files[i]+"?").setMessage("Исходный файл останется на телефоне.").setPositiveButton("Удалить",(x,y)->removeDocument(files[i])).setNegativeButton("Отмена",null).show())
   .setNeutralButton("Очистить всё",(d,w)->confirmClear()).setNegativeButton("Отмена",null).show();
 }
 void removeDocument(String file){
  if(importing)return;if(!builtInBank.isEmpty()&&ExamBank.isBank(file)){disabled.add(file);prefs.edit().putStringSet("disabled",new HashSet<>(disabled)).apply();refreshDocs();displayed=null;scheduleSearch();Toast.makeText(this,"Встроенная база отключена, её можно включить снова",Toast.LENGTH_LONG).show();return;}importing=true;add.setEnabled(false);clear.setEnabled(false);
  List<DocumentReader.Passage> next=new ArrayList<>();for(DocumentReader.Passage p:passages)if(!p.file.equals(file))next.add(p);
  io.execute(()->{try{
   save(next);if(PdfPreview.isPdf(file))PdfPreview.source(this,file).delete();if(OcrReader.isImage(file))OcrReader.imageFile(this,file).delete();
   runOnUiThread(()->{if(destroyed)return;passages=next;disabled.remove(file);prefs.edit().putStringSet("disabled",new HashSet<>(disabled)).apply();importing=false;add.setEnabled(true);clear.setEnabled(true);refreshDocs();displayed=null;scheduleSearch();});
  }catch(Exception e){runOnUiThread(()->{if(destroyed)return;importing=false;add.setEnabled(true);clear.setEnabled(true);Toast.makeText(this,"Ошибка удаления",Toast.LENGTH_LONG).show();});}});
 }
 JSONArray readHistory(){try{return new JSONArray(prefs.getString("history","[]"));}catch(Exception e){return new JSONArray();}}
 void recordHistory(String q,String source){
  if(!historyEnabled||backupBusy)return;try{
   JSONArray old=readHistory();JSONObject first=old.optJSONObject(0);
   if(first!=null&&q.equals(first.optString("q"))&&source.equals(first.optString("source")))return;
   JSONArray next=new JSONArray();next.put(new JSONObject().put("q",q).put("source",source).put("time",System.currentTimeMillis()));
   for(int i=0;i<Math.min(99,old.length());i++)next.put(old.get(i));
   prefs.edit().putString("history",next.toString()).apply();
  }catch(Exception ignored){}
 }
 void showHistory(){
  JSONArray a=readHistory();ArrayList<String> labels=new ArrayList<>();ArrayList<String> questions=new ArrayList<>();
  for(int i=0;i<a.length();i++){JSONObject h=a.optJSONObject(i);if(h==null)continue;String q=h.optString("q");questions.add(q);labels.add(q+"\n"+h.optString("source"));}
  new AlertDialog.Builder(this).setTitle("История · "+questions.size()).setItems(labels.toArray(new String[0]),(d,i)->{finalSpeech=true;query.setText(questions.get(i));query.setSelection(query.length());scheduleSearch();})
   .setNegativeButton("Закрыть",null).setNeutralButton("Очистить",(d,w)->prefs.edit().remove("history").apply()).show();
 }
 String currentVersion(){try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception e){return "1.0.0";}}
 void checkUpdates(){
  Toast.makeText(this,"Проверка GitHub…",Toast.LENGTH_SHORT).show();
  io.execute(()->{
   try{
    String base="https://api.github.com/repos/skynet909084-boop/-BLOODSKY-VoiceSearch/actions/artifacts?per_page=50";
    java.net.HttpURLConnection connection=(java.net.HttpURLConnection)new java.net.URL(base).openConnection();
    connection.setConnectTimeout(10000);connection.setReadTimeout(10000);connection.setRequestProperty("Accept","application/vnd.github+json");connection.setRequestProperty("User-Agent","BLOODSKY-VoiceSearch");
    JSONArray items;try(InputStream in=connection.getInputStream()){ByteArrayOutputStream data=new ByteArrayOutputStream();DocumentReader.copy(in,data,2*1024*1024);items=new JSONObject(data.toString("UTF-8")).getJSONArray("artifacts");}finally{connection.disconnect();}
    String latest=currentVersion();long run=0,artifact=0;
    for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);if(item.optBoolean("expired"))continue;String name=item.optString("name");if(!name.matches("BLOODSKY-VoiceSearch-\\d+\\.\\d+\\.\\d+"))continue;String v=name.substring("BLOODSKY-VoiceSearch-".length());if(versionCompare(v,latest)>0){JSONObject workflow=item.optJSONObject("workflow_run");if(workflow==null)continue;latest=v;run=workflow.optLong("id");artifact=item.optLong("id");}}
    final String version=latest;final long runId=run,artifactId=artifact;
    runOnUiThread(()->{if(destroyed)return;if(runId==0||artifactId==0){new AlertDialog.Builder(this).setTitle("Обновления").setMessage("В доступных сборках более новой версии не найдено.").setPositiveButton("OK",null).show();return;}
     new AlertDialog.Builder(this).setTitle("Доступна версия "+version).setMessage("Скачивание ZIP и установка APK выполняются вручную через GitHub.").setPositiveButton("Скачать",(d,w)->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/skynet909084-boop/-BLOODSKY-VoiceSearch/actions/runs/"+runId+"/artifacts/"+artifactId)));}catch(Exception e){Toast.makeText(this,"Браузер недоступен",Toast.LENGTH_SHORT).show();}}).setNegativeButton("Позже",null).show();
    });
   }catch(Exception e){runOnUiThread(()->{if(!destroyed)Toast.makeText(this,"Не удалось проверить GitHub",Toast.LENGTH_LONG).show();});}
  });
 }
 int versionCompare(String a,String b){try{String[] x=a.split("\\."),y=b.split("\\.");for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}}catch(Exception ignored){}return 0;}
 void showImage(LinearLayout card,LinearLayout fallback,DocumentReader.Passage p,int epoch){
  previewWorker.execute(()->{if(epoch!=previewEpoch)return;try{
   android.graphics.Bitmap image=OcrReader.decode(OcrReader.imageFile(this,p.file),2000);
   runOnUiThread(()->{if(destroyed||epoch!=previewEpoch){image.recycle();return;}addPdfImage(card,image);fallback.setVisibility(View.GONE);});
  }catch(Exception ignored){}});
 }
 void setFocusMode(boolean active){
  focusMode=active;prefs.edit().putBoolean("focus_mode",active).apply();controls.setVisibility(active?View.GONE:View.VISIBLE);
  focus.setText(active?"↙":"⛶");focus.setContentDescription(active?"Выход из полноэкранного режима":"Полноэкранный режим");
  getWindow().getDecorView().setSystemUiVisibility(active?View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION:0);
 }
 @Override public void onBackPressed(){if(focusMode){setFocusMode(false);return;}super.onBackPressed();}
 void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(i,10);}
 @Override protected void onActivityResult(int request,int result,Intent data){
  super.onActivityResult(request,result,data);if((request==12||request==13)&&result==RESULT_OK&&data!=null&&data.getData()!=null){backupOperation(data.getData(),request==13);return;}if(request==11&&result==RESULT_OK&&data!=null&&data.getData()!=null){updateBank(data.getData());return;}if(request!=10||result!=RESULT_OK||data==null)return;
  ArrayList<Uri> uris=new ArrayList<>();if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());}else if(data.getData()!=null)uris.add(data.getData());
  importing=true;add.setEnabled(false);clear.setEnabled(false);docs.setText("Чтение документов…");
  List<DocumentReader.Passage> old=new ArrayList<>(passages);
  io.execute(()->{
   ArrayList<DocumentReader.Passage> all=new ArrayList<>(old);StringBuilder errors=new StringBuilder();
   for(Uri u:uris){String name=name(u);try{
    if(!builtInBank.isEmpty()&&name.toLowerCase(Locale.ROOT).endsWith(".apk"))throw new IOException("Эталонная база уже встроена в приложение");
    List<DocumentReader.Passage> imported=DocumentReader.read(this,u,name);
    if(imported.isEmpty())throw new IOException("Текст не распознан");
    if(PdfPreview.isPdf(name))PdfPreview.store(this,u,name);
    if(OcrReader.isImage(name))OcrReader.storeImage(this,u,name);
    if(name.toLowerCase(Locale.ROOT).endsWith(".apk"))all.removeIf(p->ExamBank.isBank(p.file));else all.removeIf(p->p.file.equals(name));all.addAll(imported);
   }catch(Exception e){errors.append(name).append(": ").append(e.getMessage()).append('\n');}}
   try{save(all);}catch(Exception e){errors.append("Сохранение: ").append(e.getMessage());}
   runOnUiThread(()->{if(destroyed)return;passages=all;importing=false;add.setEnabled(true);clear.setEnabled(true);refreshDocs();scheduleSearch();if(errors.length()>0)new AlertDialog.Builder(this).setTitle("Импорт").setMessage(errors.toString()).setPositiveButton("OK",null).show();});
  });
 }
 String name(Uri u){try(Cursor c=getContentResolver().query(u,null,null,null,null)){if(c!=null&&c.moveToFirst()){int col=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(col>=0)return c.getString(col);}}catch(Exception ignored){}return u.getLastPathSegment()==null?"document":u.getLastPathSegment();}
 void refreshDocs(){Set<String> names=new LinkedHashSet<>();for(DocumentReader.Passage p:passages)names.add(p.file);int enabled=0;for(String n:names)if(!disabled.contains(n))enabled++;docs.setText("Источники: "+enabled+"/"+names.size()+" · "+passages.size()+" записей"+(builtInBank.isEmpty()?"":" · эталон встроен"));}
 void confirmClear(){new AlertDialog.Builder(this).setTitle("Очистить загруженные документы?").setMessage("Исходные файлы и встроенная эталонная база сохранятся.").setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,w)->{passages=new ArrayList<>(builtInBank);disabled.clear();prefs.edit().putStringSet("disabled",new HashSet<>(disabled)).apply();refreshDocs();scheduleSearch();io.execute(()->{new File(getFilesDir(),"passages.json").delete();PdfPreview.clear(this);OcrReader.clearImages(this);if(builtInBank.isEmpty())ExamBank.clear(this);});}).show();}
 List<DocumentReader.Passage> load(){ArrayList<DocumentReader.Passage> list=new ArrayList<>();try(FileInputStream in=openFileInput("passages.json")){ByteArrayOutputStream out=new ByteArrayOutputStream();DocumentReader.copy(in,out,128*1024*1024);JSONArray a=new JSONArray(out.toString("UTF-8"));for(int i=0;i<a.length();i++){JSONArray p=a.getJSONArray(i);list.add(new DocumentReader.Passage(p.getString(0),p.getString(1),p.getString(2),p.optString(3,"")));}}catch(Exception ignored){}return list;}
 void save(List<DocumentReader.Passage> list)throws Exception{JSONArray a=new JSONArray();for(DocumentReader.Passage p:list){if(!builtInBank.isEmpty()&&ExamBank.isBank(p.file))continue;a.put(new JSONArray().put(p.file).put(p.location).put(p.text).put(p.html));}File tmp=new File(getFilesDir(),"passages.tmp");try(FileOutputStream out=new FileOutputStream(tmp)){out.write(a.toString().getBytes("UTF-8"));}if(!tmp.renameTo(new File(getFilesDir(),"passages.json")))throw new IOException("Не удалось сохранить базу");}
 void scheduleSearch(){
  final int token=++generation;if(pending!=null)handler.removeCallbacks(pending);
  String q=query.getText().toString();List<DocumentReader.Passage> snapshot=activePassages(); final boolean complete=finalSpeech||speech==null; final boolean fromVoice=voiceInput;
  final int searchMode=mode;
  pending=()->searchWorker.execute(()->{
   if(destroyed||token!=generation)return;
   List<SearchEngine.Hit> hits=Collections.emptyList();
   if(searchMode!=2&&!q.trim().isEmpty()){
    if(indexedSnapshot!=snapshot||cachedIndex==null){cachedIndex=new SearchEngine.Index(snapshot);indexedSnapshot=snapshot;}
    hits=cachedIndex.search(q,()->destroyed||token!=generation);
    String cleaned=SearchEngine.cleanQuery(q);
    if(!cleaned.isEmpty()&&!cleaned.equals(q)&&(hits.isEmpty()||hits.get(0).score<1.5)){
     List<SearchEngine.Hit> retry=cachedIndex.search(cleaned,()->destroyed||token!=generation);
     if(!retry.isEmpty()&&(hits.isEmpty()||retry.get(0).score>hits.get(0).score))hits=retry;
    }
   }
   final List<SearchEngine.Hit> found=hits;
   runOnUiThread(()->{if(!destroyed&&token==generation)render(found,q,complete,fromVoice);});
  });
  handler.postDelayed(pending,complete?(speech==null&&mode!=0?650:0):280);
 }
 CharSequence highlight(String body,String q){
  SpannableString span=new SpannableString(body);
  for(String word:q.trim().split("\\s+")){
   if(word.isEmpty())continue;
   Matcher m=Pattern.compile(Pattern.quote(word),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(body);
   while(m.find())span.setSpan(new BackgroundColorSpan(Color.rgb(122,90,25)),m.start(),m.end(),0);
  }
  return span;
 }
 int overlap(String a,String b){
  int max=Math.min(110,Math.min(a.length(),b.length()));
  for(int n=max;n>=15;n--)if(a.regionMatches(a.length()-n,b,0,n))return n;
  return 0;
 }
 String contextAfter(int index,int limit,int chars){
  if(index<0||index>=passages.size())return "";
  DocumentReader.Passage first=passages.get(index);String previous=first.text;
  StringBuilder out=new StringBuilder();
  for(int i=index+1;i<passages.size()&&i<=index+limit;i++){
   DocumentReader.Passage next=passages.get(i);
   if(!next.file.equals(first.file))break;
   int n=next.location.equals(passages.get(i-1).location)?overlap(previous,next.text):0;
   String part=next.text.substring(n).trim();
   if(!part.isEmpty()){
    if(out.length()>0)out.append(n>0?" ":"\n\n");
    out.append(part);
   }
   previous=next.text;
   if(out.length()>=chars)break;
  }
  return out.toString();
 }
 void render(List<SearchEngine.Hit> hits,String q,boolean complete,boolean fromVoice){
  if(protectSpeech&&fromVoice&&displayed!=null&&!q.trim().isEmpty()&&mode!=2&&(hits.isEmpty()||hits.get(0).score<.78)&&SearchEngine.norm(q).split(" ").length<5){count.setText("Сохранён предыдущий результат · новая короткая фраза не распознана как вопрос");return;}
  if(protectSpeech&&fromVoice&&displayed!=null&&!complete&&(hits.isEmpty()||hits.get(0).score<1.5))return;
  if(complete&&!q.trim().isEmpty())recordHistory(q,mode==2||(mode==1&&(hits.isEmpty()||hits.get(0).score<1.5))?"Google":hits.isEmpty()?"Нет совпадений":hits.get(0).p.file+" · "+hits.get(0).p.location);
  if(q.trim().isEmpty()){hideGoogle();}
  else if(mode==2||(mode==1&&(hits.isEmpty()||hits.get(0).score<1.5))){if(complete)showGoogle(q);return;}
  else if(mode==1&&!complete&&google.getVisibility()==View.VISIBLE){return;}
  else{hideGoogle();}
  if(!complete&&q.trim().split("\\s+").length<3&&displayed!=null)return;
  if(hits.isEmpty()&&!complete&&displayed!=null)return;
  if(!complete&&!hits.isEmpty()&&displayed==hits.get(0).p)return;
  boolean changed=hits.isEmpty()||displayed!=hits.get(0).p;
  displayed=hits.isEmpty()?null:hits.get(0).p;
  final int epoch=++previewEpoch;
  renderedQuery=q;results.removeAllViews();
  count.setText(q.trim().isEmpty()?"Результаты поиска":hits.isEmpty()?"Совпадений нет":"Найдено: "+hits.size()+" · вопрос и продолжение");
  if(hasConflictingBankAnswers(hits)){TextView warning=label("Внимание: одинаковый вопрос имеет разные отмеченные ответы в эталонной базе. Сравните источники и нормы.",15);warning.setTextColor(Color.rgb(255,200,105));results.addView(warning);}
  int pdfPreviews=0;
  for(int rank=0;rank<hits.size()&&rank<8;rank++){
   SearchEngine.Hit h=hits.get(rank);
   int index=passages.indexOf(h.p);
   LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(dp(5),dp(7),dp(5),dp(7));card.setBackgroundColor(Color.rgb(36,41,52));
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);results.addView(card,lp);
   TextView meta=label((h.score>=2?"Точное совпадение · ":h.score>=1.5?"Частичное совпадение · ":"Приблизительное совпадение · ")+h.p.file+" · "+h.p.location,13);meta.setTextColor(h.score>=2?Color.rgb(102,218,165):Color.rgb(255,200,105));card.addView(meta);
   LinearLayout textFallback=new LinearLayout(this);textFallback.setOrientation(1);
   boolean hasPdf=PdfPreview.pageNumber(h.p)>0;
   if(hasPdf&&PdfPreview.source(this,h.p.file).isFile()&&pdfPreviews<1){pdfPreviews++;showPdf(card,textFallback,h.p,q,epoch);}
   else if(hasPdf&&!PdfPreview.source(this,h.p.file).isFile()){TextView note=label("Для показа оригинала PDF добавьте этот файл повторно",13);note.setTextColor(Color.rgb(255,200,105));card.addView(note);}
   card.addView(textFallback);
   if(ExamBank.isBank(h.p.file)){showExam(textFallback,h.p);continue;}
   if(OcrReader.isImage(h.p.file)&&OcrReader.imageFile(this,h.p.file).isFile()){showImage(card,textFallback,h.p,epoch);}
   if(!h.p.html.isEmpty()){showOffice(textFallback,index,rank==0?18:8);continue;}
   if(h.p.file.toLowerCase(Locale.ROOT).matches(".*\\.(docx|xlsx)$")){TextView note=label("Для отображения форматирования импортируйте файл повторно",13);note.setTextColor(Color.rgb(255,200,105));textFallback.addView(note);}
   TextView body=label("",19);body.setText(highlight(h.p.text,q));body.setTextColor(Color.WHITE);body.setTextIsSelectable(true);textFallback.addView(body);
   String continuation=contextAfter(index,rank==0?18:8,rank==0?3500:1100);
   if(!continuation.isEmpty()){
    View line=new View(this);line.setBackgroundColor(Color.rgb(79,89,105));LinearLayout.LayoutParams lineLp=new LinearLayout.LayoutParams(-1,dp(1));lineLp.topMargin=dp(10);lineLp.bottomMargin=dp(8);textFallback.addView(line,lineLp);
    TextView title=label("Далее в документе",13);title.setTextColor(Color.rgb(135,209,255));textFallback.addView(title);
    TextView context=label(continuation,18);context.setTextColor(Color.WHITE);context.setTextIsSelectable(true);textFallback.addView(context);
   }
  }
  if(changed)scroll.post(()->scroll.scrollTo(0,0));
 }
 Set<String> markedAnswers(DocumentReader.Passage p){
  Set<String> out=new HashSet<>();
  Matcher matcher=Pattern.compile("<font color=\"#14652A\"><b>✓ (.*?)</b></font>",Pattern.DOTALL).matcher(p.html);
  while(matcher.find()){String s=matcher.group(1).replaceFirst("^\\s*\\d+\\.\\s*","");String plain=Html.fromHtml(s).toString();out.add(SearchEngine.norm(plain));}
  return out;
 }
 boolean hasConflictingBankAnswers(List<SearchEngine.Hit> hits){
  if(hits.isEmpty())return false;
  String target=SearchEngine.norm(hits.get(0).p.text);Set<String> first=null;
  for(SearchEngine.Hit h:hits){
   if(!ExamBank.isBank(h.p.file)||!target.equals(SearchEngine.norm(h.p.text)))continue;
   Set<String> answer=markedAnswers(h.p);if(answer.isEmpty())continue;
   if(first==null)first=answer;else if(!first.equals(answer))return true;
  }
  return false;
 }
 void showExam(LinearLayout container,DocumentReader.Passage p){
  container.setBackgroundColor(Color.WHITE);container.setPadding(dp(9),dp(10),dp(9),dp(10));
  TextView body=label("",18);body.setTextColor(Color.BLACK);body.setTextIsSelectable(true);
  body.setText(android.os.Build.VERSION.SDK_INT>=24?Html.fromHtml(p.html,Html.FROM_HTML_MODE_LEGACY):Html.fromHtml(p.html));container.addView(body);
  File picture=ExamBank.image(this,p.location);
  if(picture!=null&&picture.isFile()){
   try{android.graphics.Bitmap bitmap=OcrReader.decode(picture,1600);addPdfImage(container,bitmap);}catch(Exception ignored){}
  }
 }
 void showOffice(LinearLayout container,int index,int limit){
  if(index<0||index>=passages.size())return;
  DocumentReader.Passage first=passages.get(index);String last=null;int shown=0,chars=0;
  container.setBackgroundColor(Color.WHITE);container.setPadding(dp(8),dp(8),dp(8),dp(8));
  for(int i=index;i<passages.size()&&shown<limit&&chars<6500;i++){
   DocumentReader.Passage p=passages.get(i);
   if(!first.file.equals(p.file))break;
   if(p.location.equals(last))continue;last=p.location;
   TextView body=label("",18);body.setTextColor(Color.BLACK);body.setTextIsSelectable(true);
   if(!p.html.isEmpty())body.setText(android.os.Build.VERSION.SDK_INT>=24?Html.fromHtml(p.html,Html.FROM_HTML_MODE_LEGACY):Html.fromHtml(p.html));
   else body.setText(p.text);
   
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(7);container.addView(body,lp);
   chars+=body.length();shown++;
  }
 }
 void hideGoogle(){
  if(google.getVisibility()==View.VISIBLE){google.stopLoading();google.setVisibility(View.GONE);scroll.setVisibility(View.VISIBLE);lastWebQuery="";}
 }
 void showGoogle(String q){
  String text=q.trim();if(text.isEmpty())return;
  if(google.getVisibility()==View.VISIBLE&&text.equals(lastWebQuery))return;
  ++previewEpoch;displayed=null;results.removeAllViews();scroll.setVisibility(View.GONE);google.setVisibility(View.VISIBLE);
  count.setText(mode==1?"Надёжного совпадения нет · Google":"Google · результаты интернета");
  lastWebQuery=text;google.stopLoading();
  google.loadUrl(new Uri.Builder().scheme("https").authority("www.google.com").path("search").appendQueryParameter("q",text).appendQueryParameter("hl","ru").build().toString());
 }
 void showPdf(LinearLayout card,LinearLayout fallback,DocumentReader.Passage p,String q,int epoch){
  LinearLayout preview=new LinearLayout(this);preview.setOrientation(1);card.addView(preview);
  TextView info=label("Загрузка оригинальной страницы PDF…",13);info.setTextColor(Color.rgb(135,209,255));preview.addView(info);
  int width=Math.min(1800,Math.max(950,getResources().getDisplayMetrics().widthPixels*2));
  previewWorker.execute(()->{
   if(epoch!=previewEpoch)return;
   try{
    PdfPreview.Result image=PdfPreview.render(this,p,q,width);
    runOnUiThread(()->{
     if(destroyed||epoch!=previewEpoch){image.recycle();return;}
     info.setText(image.localized?"Оригинальный фрагмент PDF":"Оригинальная страница PDF · точное место не определено");
     addPdfImage(preview,image.page);
     if(image.next!=null){
      TextView next=label("Продолжение · следующая страница",13);next.setTextColor(Color.rgb(135,209,255));preview.addView(next);
      addPdfImage(preview,image.next);
     }
     fallback.setVisibility(View.GONE);
    });
   }catch(Exception e){runOnUiThread(()->{if(!destroyed&&epoch==previewEpoch)info.setText("Не удалось показать PDF · отображается текст");});}
  });
 }
 void addPdfImage(LinearLayout container,android.graphics.Bitmap bitmap){
  ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setImageBitmap(bitmap);image.setContentDescription("Оригинальное изображение страницы PDF");
  container.addView(image,new LinearLayout.LayoutParams(-1,-2));
 }
 void start(){
  if(loading||model==null||!bankReady||backupBusy)return;
  if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},20);return;}
  try{recognizer=new Recognizer(model,16000f);speech=new SpeechService(recognizer,16000f);if(!speech.startListening(this))throw new IOException("Микрофон недоступен");mic.setText("Остановить прослушивание");status.setText(mode==0?"● Слушаю · офлайн":"● Слушаю · онлайн-поиск разрешён");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
  catch(Exception e){stop();status.setText("Ошибка микрофона: "+e.getMessage());}
 }
 void stop(){++generation;if(pending!=null)handler.removeCallbacks(pending);SpeechService s=speech;speech=null;if(s!=null){s.stop();s.shutdown();}if(recognizer!=null){recognizer.close();recognizer=null;}mic.setText("Начать прослушивание");status.setText(model==null?"Модель не готова":"Прослушивание остановлено");getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==20&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)start();}
 void handle(String json,String key){try{String t=new JSONObject(json).optString(key).trim();if(!t.isEmpty()&&speech!=null){finalSpeech=!"partial".equals(key);voiceInput=true;try{if(!t.equals(query.getText().toString())){query.setText(t);query.setSelection(query.length());}else if(finalSpeech)scheduleSearch();}finally{voiceInput=false;}}}catch(Exception ignored){}}
 @Override public void onPartialResult(String s){handle(s,"partial");}
 @Override public void onResult(String s){handle(s,"text");}
 @Override public void onFinalResult(String s){handle(s,"text");}
 @Override public void onError(Exception e){stop();status.setText("Ошибка: "+e.getMessage());}
 @Override public void onTimeout(){stop();}
 @Override protected void onStop(){super.onStop();if(speech!=null)stop();}
 @Override public void onConfigurationChanged(android.content.res.Configuration config){super.onConfigurationChanged(config);if(focusMode)setFocusMode(true);}
 @Override protected void onDestroy(){destroyed=true;previewEpoch++;if(google!=null){google.stopLoading();google.destroy();}previewWorker.shutdownNow();if(speech!=null)stop();if(model!=null)model.close();handler.removeCallbacksAndMessages(null);io.shutdown();searchWorker.shutdownNow();super.onDestroy();}
}
