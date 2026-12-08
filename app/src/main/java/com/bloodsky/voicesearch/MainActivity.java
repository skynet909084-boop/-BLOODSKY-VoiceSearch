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
 final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
 List<DocumentReader.Passage> passages=new ArrayList<>();
 Model model; SpeechService speech; Recognizer recognizer;
 TextView status, docs, count; EditText query; LinearLayout results; Button mic,add,clear;
 boolean loading=true, importing=false, destroyed=false; int generation=0;
 Runnable pending;
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 TextView label(String t,int size){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);return v;}
 Button button(String t){Button b=new Button(this);b.setText(t);b.setAllCaps(false);return b;}
 @Override public void onCreate(Bundle b){
  super.onCreate(b);PDFBoxResourceLoader.init(getApplicationContext());
  LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(16),dp(12),dp(16),dp(12));root.setBackgroundColor(Color.rgb(20,23,30));setContentView(root);
  TextView title=label("BLOODSKY · VoiceSearch",24);title.setTextColor(Color.WHITE);root.addView(title);
  status=label("Подготовка русской модели…",14);root.addView(status);
  LinearLayout buttons=new LinearLayout(this);add=button("+ Документы");clear=button("Очистить");
  buttons.addView(add,new LinearLayout.LayoutParams(0,-2,1));buttons.addView(clear,new LinearLayout.LayoutParams(0,-2,1));root.addView(buttons);
  docs=label("Документы: 0",14);root.addView(docs);
  mic=button("Начать прослушивание");mic.setEnabled(false);root.addView(mic);
  query=new EditText(this);query.setSingleLine(false);query.setMaxLines(3);query.setHint("Произнесите или введите фразу");root.addView(query);
  count=label("Результаты поиска",15);root.addView(count);
  ScrollView scroll=new ScrollView(this);results=new LinearLayout(this);results.setOrientation(1);scroll.addView(results);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
  add.setOnClickListener(v->pick());clear.setOnClickListener(v->confirmClear());mic.setOnClickListener(v->{if(speech!=null)stop();else start();});
  query.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int before,int c){scheduleSearch();}public void afterTextChanged(Editable e){}});
  add.setEnabled(false);clear.setEnabled(false);
  io.execute(()->{List<DocumentReader.Passage> saved=load();runOnUiThread(()->{if(destroyed)return;passages=saved;add.setEnabled(true);clear.setEnabled(true);refreshDocs();scheduleSearch();});});
  StorageService.unpack(this,"model-ru","model",m->{if(destroyed){m.close();return;}model=m;loading=false;mic.setEnabled(true);status.setText("Готово · распознавание офлайн");},e->{loading=false;status.setText("Ошибка модели: "+e.getMessage());});
 }
 void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(i,10);}
 @Override protected void onActivityResult(int request,int result,Intent data){
  super.onActivityResult(request,result,data);if(request!=10||result!=RESULT_OK||data==null)return;
  ArrayList<Uri> uris=new ArrayList<>();if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());}else if(data.getData()!=null)uris.add(data.getData());
  importing=true;add.setEnabled(false);clear.setEnabled(false);docs.setText("Чтение документов…");
  List<DocumentReader.Passage> old=new ArrayList<>(passages);
  io.execute(()->{
   ArrayList<DocumentReader.Passage> all=new ArrayList<>(old);StringBuilder errors=new StringBuilder();
   for(Uri u:uris){String name=name(u);try{
    List<DocumentReader.Passage> imported=DocumentReader.read(this,u,name);
    if(imported.isEmpty())throw new IOException("Нет извлекаемого текста (возможно, скан)");
    all.removeIf(p->p.file.equals(name));all.addAll(imported);
   }catch(Exception e){errors.append(name).append(": ").append(e.getMessage()).append('\n');}}
   try{save(all);}catch(Exception e){errors.append("Сохранение: ").append(e.getMessage());}
   runOnUiThread(()->{if(destroyed)return;passages=all;importing=false;add.setEnabled(true);clear.setEnabled(true);refreshDocs();scheduleSearch();if(errors.length()>0)new AlertDialog.Builder(this).setTitle("Импорт").setMessage(errors.toString()).setPositiveButton("OK",null).show();});
  });
 }
 String name(Uri u){try(Cursor c=getContentResolver().query(u,null,null,null,null)){if(c!=null&&c.moveToFirst()){int col=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(col>=0)return c.getString(col);}}catch(Exception ignored){}return u.getLastPathSegment()==null?"document":u.getLastPathSegment();}
 void refreshDocs(){Set<String> names=new LinkedHashSet<>();for(DocumentReader.Passage p:passages)names.add(p.file);docs.setText("Документы: "+names.size()+" · "+passages.size()+" фрагментов"+(names.isEmpty()?"":"\n"+android.text.TextUtils.join(", ",names)));}
 void confirmClear(){new AlertDialog.Builder(this).setTitle("Удалить локальную поисковую базу?").setMessage("Исходные файлы не удаляются.").setNegativeButton("Отмена",null).setPositiveButton("Очистить",(d,w)->{passages=new ArrayList<>();refreshDocs();scheduleSearch();io.execute(()->{new File(getFilesDir(),"passages.json").delete();});}).show();}
 List<DocumentReader.Passage> load(){ArrayList<DocumentReader.Passage> list=new ArrayList<>();try(FileInputStream in=openFileInput("passages.json")){ByteArrayOutputStream out=new ByteArrayOutputStream();DocumentReader.copy(in,out,128*1024*1024);JSONArray a=new JSONArray(out.toString("UTF-8"));for(int i=0;i<a.length();i++){JSONArray p=a.getJSONArray(i);list.add(new DocumentReader.Passage(p.getString(0),p.getString(1),p.getString(2)));}}catch(Exception ignored){}return list;}
 void save(List<DocumentReader.Passage> list)throws Exception{JSONArray a=new JSONArray();for(DocumentReader.Passage p:list)a.put(new JSONArray().put(p.file).put(p.location).put(p.text));File tmp=new File(getFilesDir(),"passages.tmp");try(FileOutputStream out=new FileOutputStream(tmp)){out.write(a.toString().getBytes("UTF-8"));}if(!tmp.renameTo(new File(getFilesDir(),"passages.json")))throw new IOException("Не удалось сохранить базу");}
 void scheduleSearch(){
  final int token=++generation;if(pending!=null)handler.removeCallbacks(pending);
  String q=query.getText().toString();List<DocumentReader.Passage> snapshot=passages;
  pending=()->searchWorker.execute(()->{List<SearchEngine.Hit> hits=SearchEngine.search(snapshot,q);runOnUiThread(()->{if(!destroyed&&token==generation)render(hits,q);});});
  handler.postDelayed(pending,180);
 }
 void render(List<SearchEngine.Hit> hits,String q){
  results.removeAllViews();count.setText(q.trim().isEmpty()?"Результаты поиска":hits.isEmpty()?"Совпадений нет":"Показано совпадений: "+hits.size());
  String[] words=q.trim().split("\\s+");
  for(SearchEngine.Hit h:hits){
   LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(dp(12),dp(10),dp(12),dp(10));card.setBackgroundColor(Color.rgb(36,41,52));
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);results.addView(card,lp);
   TextView meta=label(h.p.file+" · "+h.p.location+" · "+(h.score>=2?"точное": "похожее"),13);meta.setTextColor(Color.rgb(135,209,255));card.addView(meta);
   SpannableString span=new SpannableString(h.p.text);
   for(String word:words){if(word.isEmpty())continue;Matcher m=Pattern.compile(Pattern.quote(word),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(h.p.text);while(m.find()){span.setSpan(new BackgroundColorSpan(Color.rgb(122,90,25)),m.start(),m.end(),0);}}
   TextView body=label("",18);body.setText(span);body.setTextIsSelectable(true);card.addView(body);
  }
 }
 void start(){
  if(loading||model==null)return;
  if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},20);return;}
  try{recognizer=new Recognizer(model,16000f);speech=new SpeechService(recognizer,16000f);if(!speech.startListening(this))throw new IOException("Микрофон недоступен");mic.setText("Остановить прослушивание");status.setText("● Слушаю · офлайн");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
  catch(Exception e){stop();status.setText("Ошибка микрофона: "+e.getMessage());}
 }
 void stop(){SpeechService s=speech;speech=null;if(s!=null){s.stop();s.shutdown();}if(recognizer!=null){recognizer.close();recognizer=null;}mic.setText("Начать прослушивание");status.setText(model==null?"Модель не готова":"Прослушивание остановлено");getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==20&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)start();}
 void handle(String json,String key){try{String t=new JSONObject(json).optString(key).trim();if(!t.isEmpty()&&speech!=null){query.setText(t);query.setSelection(query.length());}}catch(Exception ignored){}}
 @Override public void onPartialResult(String s){handle(s,"partial");}
 @Override public void onResult(String s){handle(s,"text");}
 @Override public void onFinalResult(String s){handle(s,"text");}
 @Override public void onError(Exception e){stop();status.setText("Ошибка: "+e.getMessage());}
 @Override public void onTimeout(){stop();}
 @Override protected void onStop(){super.onStop();if(speech!=null)stop();}
 @Override protected void onDestroy(){destroyed=true;if(speech!=null)stop();if(model!=null)model.close();handler.removeCallbacksAndMessages(null);io.shutdown();searchWorker.shutdownNow();super.onDestroy();}
}
