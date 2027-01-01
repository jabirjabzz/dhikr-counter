package com.jabir.dhikr;
import java.nio.*;import java.nio.file.*;import java.util.*;
public class CountTest{
 static short[] rd(String f)throws Exception{ByteBuffer b=ByteBuffer.wrap(Files.readAllBytes(Paths.get(f))).order(ByteOrder.LITTLE_ENDIAN);short[] s=new short[b.remaining()/2];b.asShortBuffer().get(s);return s;}
 static int live(Voice v,short[] p){final int[] n={0};final Matcher m=new Matcher(v.templates,v.scale,v.limit);
  Features f=new Features(v.peak,v.mean);short[] c=new short[1600];
  for(int i=0;i+1600<=p.length;i+=1600){System.arraycopy(p,i,c,0,1600);f.push(c,1600,(x,s,l)->{if(m.step(x,s)!=null)n[0]++;});}return n[0];}
 public static void main(String[] a)throws Exception{
  String[] sets={"normal","nopause","fast","slow","talk","others"};int[] err=new int[6],ex=new int[6];int N=0;
  for(String ln:Files.readAllLines(Paths.get("d/list.txt"))){String d=ln.split(" ")[0];
   List<Features.Take> t=new ArrayList<>();for(int i=0;i<3;i++){short[] p=rd(d+"/t"+i+".raw");Features.Take k=Features.analyse(p,p.length);if(k!=null)t.add(k);}
   if(t.size()<3){System.out.println(ln+" TAKES FAILED "+t.size());continue;}
   Voice v=Voice.fromTakes(t);float l0=v.limit;short[] p=rd(d+"/cal.raw");Voice.Check c=v.calibrate(p,p.length,10);
   java.io.ByteArrayOutputStream bo=new java.io.ByteArrayOutputStream();v.write(bo);v=Voice.read(new java.io.ByteArrayInputStream(bo.toByteArray()));
   StringBuilder s=new StringBuilder(String.format("%-34s cal=%d lim %.2f>%.2f",ln.split(" ")[1],c.heard,l0,v.limit));N++;
   for(int i=0;i<6;i++){int g=live(v,rd(d+"/"+sets[i]+".raw"));int e=Math.abs(g-(i<4?33:0));err[i]+=e;if(e==0)ex[i]++;s.append("  "+sets[i]+"="+g);}
   System.out.println(s);}
  for(int i=0;i<6;i++)System.out.printf("%s: exact %d/%d, total error %d of %d%n",sets[i],ex[i],N,err[i],i<4?33*N:0);
 }}
