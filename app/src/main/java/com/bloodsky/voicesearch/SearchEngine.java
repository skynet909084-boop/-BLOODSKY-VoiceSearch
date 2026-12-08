package com.bloodsky.voicesearch;
import java.util.*;

final class SearchEngine {
 static String norm(String text){return text.toLowerCase(Locale.ROOT).replace('ё','е').replaceAll("[^\\p{L}\\p{N}]+"," ").trim();}
 static class Hit {
  final DocumentReader.Passage p; final double score;
  Hit(DocumentReader.Passage p,double score){this.p=p;this.score=score;}
 }
 static List<Hit> search(List<DocumentReader.Passage> passages,String query){
  String q=norm(query);ArrayList<Hit> hits=new ArrayList<>();if(q.isEmpty())return hits;
  String[] words=q.split(" ");
  for(DocumentReader.Passage p:passages){
   String t=norm(p.text);
   double score=0;
   if((" "+t+" ").contains(" "+q+" "))score=2.0;
   else if(t.contains(q))score=1.5;
   else{
    String[] tokens=t.split(" ");double sum=0;
    for(String w:words){
     double best=0;
     for(String token:tokens){
      if(token.equals(w)){best=1;break;}
      if(w.length()>=4&&token.startsWith(w.substring(0,w.length()-1)))best=Math.max(best,.75);
      else if(w.length()>=5&&Math.abs(token.length()-w.length())<=1&&distanceOne(token,w))best=Math.max(best,.65);
     }
     sum+=best;
    }
    score=sum/words.length;
   }
   if(score>=.60)hits.add(new Hit(p,score));
  }
  hits.sort((a,b)->Double.compare(b.score,a.score));
  return new ArrayList<>(hits.subList(0,Math.min(30,hits.size())));
 }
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
