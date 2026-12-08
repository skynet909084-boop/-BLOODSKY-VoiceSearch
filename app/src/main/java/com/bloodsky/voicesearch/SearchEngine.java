package com.bloodsky.voicesearch;
import java.util.*;

import java.util.regex.Pattern;

final class SearchEngine {
 interface Cancel {boolean cancelled();}
 static final Pattern NONWORD=Pattern.compile("[^\\p{L}\\p{N}]+");
 static String norm(String text){String t=NONWORD.matcher(text.toLowerCase(Locale.ROOT).replace('ё','е')).replaceAll(" ").trim();
  return t.replaceAll("(?<![\\p{L}\\p{N}])п у э(?![\\p{L}\\p{N}])","пуэ")
   .replaceAll("(?<![\\p{L}\\p{N}])п т э э п(?![\\p{L}\\p{N}])","птээп")
   .replaceAll("(?<![\\p{L}\\p{N}])п о т э э(?![\\p{L}\\p{N}])","потээ")
   .replaceAll("(?<![\\p{L}\\p{N}])у з о(?![\\p{L}\\p{N}])","узо");}
 static final Set<String> STOP=new HashSet<>(Arrays.asList("в","на","и","с","по","из","для","к","от","о","об","а","или","у","при","это","что","как","какие","какой","какая","какое","каких","когда","где","которые"));
 static final Set<String> NEG=new HashSet<>(Arrays.asList("не","нельзя","запрещается","запрещено","недопустимо","нет","без","кроме","исключением"));
 static String stem(String w){
  if(w.length()<5||NEG.contains(w)||w.matches("\\d+"))return w;
  String[] endings={"иями","ями","ами","ыми","ими","ого","ему","ому","ая","яя","ое","ее","ые","ие","ый","ий","ой","ых","их","ую","юю","ам","ям","ах","ях","ов","ев","ом","ем","а","я","ы","и","у","ю","е","о"};
  for(String end:endings)if(w.endsWith(end)&&w.length()-end.length()>=4)return w.substring(0,w.length()-end.length());
  return w;
 }
 static Set<String> special(String[] tokens,boolean number){
  Set<String> out=new HashSet<>();for(String w:tokens)if(number?w.matches("\\d+"):NEG.contains(w))out.add(w);return out;
 }
 static boolean incompatible(String[] query,String[] text){
  Set<String> qn=special(query,true),tn=special(text,true);
  if(!qn.isEmpty()&&!tn.containsAll(qn))return true;
  return !special(query,false).equals(special(text,false));
 }
 static class Hit {
  final DocumentReader.Passage p; final double score;
  Hit(DocumentReader.Passage p,double score){this.p=p;this.score=score;}
 }
 static final class Entry {
  final DocumentReader.Passage p;final String normalized;final String[] tokens;final int order;
  Entry(DocumentReader.Passage p,int order){this.p=p;this.order=order;normalized=norm(p.text);tokens=normalized.split(" ");}
 }
 static final class Ranked {
  final Entry e;final double score;
  Ranked(Entry e,double score){this.e=e;this.score=score;}
 }
 static final class Index {
  final Entry[] entries;
  final Map<String,List<Integer>> postings=new HashMap<>();
  final Map<String,List<String>> prefixes=new HashMap<>();
  final Map<String,List<String>> stems=new HashMap<>();
  final Map<Integer,List<String>> lengths=new HashMap<>();
  Index(List<DocumentReader.Passage> passages){
   entries=new Entry[passages.size()];
   for(int i=0;i<entries.length;i++){
    Entry e=new Entry(passages.get(i),i);entries[i]=e;
    for(String w:new HashSet<>(Arrays.asList(e.tokens))){
     if(w.isEmpty())continue;
     List<Integer> ids=postings.get(w);
     if(ids==null){ids=new ArrayList<>();postings.put(w,ids);
      if(w.length()>=3)prefixes.computeIfAbsent(w.substring(0,3),k->new ArrayList<>()).add(w);
      if(w.length()>=5)stems.computeIfAbsent(stem(w),k->new ArrayList<>()).add(w);
      lengths.computeIfAbsent(w.length(),k->new ArrayList<>()).add(w);
     }
     ids.add(i);
    }
   }
  }
  List<Hit> search(String query,Cancel cancelled){
   String q=norm(query);if(q.isEmpty())return Collections.emptyList();
   String[] words=q.split(" ");Map<String,Map<String,Double>> matches=new HashMap<>();
   BitSet candidates=new BitSet(entries.length);
   for(String word:new LinkedHashSet<>(Arrays.asList(words))){
    if(cancelled.cancelled())return Collections.emptyList();
    Map<String,Double> m=new HashMap<>();matches.put(word,m);
    if(postings.containsKey(word))m.put(word,1.0);
    if(word.length()>=4){
     List<String> group=prefixes.get(word.substring(0,3));
     if(group!=null)for(String w:group){
      if(w.startsWith(word.substring(0,word.length()-1)))m.putIfAbsent(w,.75);
      else if(word.length()>=5&&Math.abs(w.length()-word.length())<=1&&distanceOne(w,word))m.putIfAbsent(w,.65);
     }
    }
    // Preserve one-character typing/recognition errors even near the start of a word.
    if(word.length()>=5){
     List<String> related=stems.get(stem(word));if(related!=null)for(String w:related)m.putIfAbsent(w,.85);
     for(int len=word.length()-1;len<=word.length()+1;len++){
      if(cancelled.cancelled())return Collections.emptyList();
      List<String> group=lengths.get(len);if(group==null)continue;
      for(String w:group)if(!m.containsKey(w)&&distanceOne(w,word))m.put(w,.65);
     }
    }
    for(String w:m.keySet())for(int id:postings.get(w))candidates.set(id);
   }
   ArrayList<Ranked> hits=new ArrayList<>();
   // A literal substring can span punctuation or an incomplete word, so check every cached string.
   for(int i=0;i<entries.length;i++){
    if((i&127)==0&&cancelled.cancelled())return Collections.emptyList();
    Entry e=entries[i];String t=e.normalized;double score=0;
    int pos=t.indexOf(q);
    if(pos>=0){
     boolean exact=false;int at=pos;
     while(at>=0){int end=at+q.length();if((at==0||t.charAt(at-1)==' ')&&(end==t.length()||t.charAt(end)==' ')){exact=true;break;}at=t.indexOf(q,at+1);}
     score=t.equals(q)?2.2:exact?2.0:1.5;
     if(ExamBank.isBank(e.p.file)&&!t.equals(q)&&incompatible(words,e.tokens))score=Math.min(score,.59);
    }else if(candidates.get(i)){
     double sum=0,total=0;
     for(String w:words){
      double weight=STOP.contains(w)?.25:1.0;List<Integer> ids=postings.get(w);if(ids!=null&&!STOP.contains(w))weight+=Math.min(2.0,Math.log((entries.length+1.0)/(ids.size()+1.0))*.35);
      Map<String,Double> m=matches.get(w);double best=0;
      for(String token:e.tokens){Double val=m.get(token);if(val!=null)best=Math.max(best,val);if(best==1)break;}
      sum+=best*weight;total+=weight;
     }
     score=total==0?0:sum/total;
     if(ExamBank.isBank(e.p.file)&&incompatible(words,e.tokens))score=Math.min(score,.59);
    }
    if(score>=.60)hits.add(new Ranked(e,score));
   }
   hits.sort((a,b)->{int cmp=Double.compare(b.score,a.score);if(cmp!=0)return cmp;int source=Integer.compare(ExamBank.priority(a.e.p.file),ExamBank.priority(b.e.p.file));return source!=0?source:Integer.compare(a.e.order,b.e.order);});
   ArrayList<Hit> out=new ArrayList<>();for(int i=0;i<Math.min(30,hits.size());i++){Ranked r=hits.get(i);out.add(new Hit(r.e.p,r.score));}
   return out;
  }
 }
 static String cleanQuery(String raw){
  return raw.replaceFirst("(?iu)^\\s*(?:так[,.]?\\s+|ну[,.]?\\s+|следующий вопрос[,:.]?\\s+|вопрос номер\\s+\\d+[,:.]?\\s+)+","").trim();
 }
 static List<Hit> search(List<DocumentReader.Passage> passages,String query){return new Index(passages).search(query,()->false);}
 static boolean distanceOne(String a,String b){
  int i=0,j=0,d=0;
  while(i<a.length()&&j<b.length()){
   if(a.charAt(i)==b.charAt(j)){i++;j++;continue;}
   if(++d>1)return false;
   if(a.length()>=b.length())i++;
   if(b.length()>=a.length())j++;
  }
  return d+(a.length()-i)+(b.length()-j)<=1;
 }
}
