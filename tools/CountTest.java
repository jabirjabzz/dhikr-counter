package com.jabir.dhikr;
import java.nio.*;import java.nio.file.*;import java.util.*;
public class CountTest{
 static short[] rd(String f)throws Exception{ByteBuffer b=ByteBuffer.wrap(Files.readAllBytes(Paths.get(f))).order(ByteOrder.LITTLE_ENDIAN);short[] s=new short[b.remaining()/2];b.asShortBuffer().get(s);return s;}
 static int live(Voice v,short[] p){final int[] n={0};final Matcher m=new Matcher(v.templates,v.scale,v.limit);
  Features f=new Features(v.peak,v.mean);short[] c=new short[1600];
  for(int i=0;i+1600<=p.length;i+=1600){System.arraycopy(p,i,c,0,1600);f.push(c,1600,(x,s,l)->{if(m.step(x,s)!=null)n[0]++;});}return n[0];}
 static int bad=0;static short[] buzz(short[] p){int a=p.length/3;for(int i=0;i<8000;i++){double x=p[a+i]+25000*Math.signum(Math.sin(2*Math.PI*190*i/16000.));p[a+i]=(short)Math.max(-32767,Math.min(32767,x));}return p;}
 public static void main(String[] a)throws Exception{
  String[] sets={"normal","nopause","fast","slow","talk","others","buzz"};int[] err=new int[7],ex=new int[7];int N=0;
  for(String ln:Files.readAllLines(Paths.get("d/list.txt"))){String d=ln.split(" ")[0];
   float l0=0;short[] p=rd(d+"/cal.raw");Voice.Check c=new Voice.Check();long t0=System.nanoTime();Voice v=Voice.learn(p,p.length,10,c);l0=(System.nanoTime()-t0)/1e9f;if(v==null||v.templates.isEmpty()){System.out.println(ln+" FAILED");bad++;for(int i=0;i<4;i++)err[i]+=33;N++;continue;}
   java.io.ByteArrayOutputStream bo=new java.io.ByteArrayOutputStream();v.write(bo);v=Voice.read(new java.io.ByteArrayInputStream(bo.toByteArray()));
   StringBuilder s=new StringBuilder(String.format("%-34s cal=%d sec %.1f lim %.2f",ln.split(" ")[1],c.heard+(c.exact?0:100*(bad++*0+1)),l0,v.limit));N++;
   for(int i=0;i<7;i++){int g=live(v,i==6?buzz(rd(d+"/normal.raw")):rd(d+"/"+sets[i]+".raw"));int e=Math.abs(g-(i<4||i==6?33:0));err[i]+=e;if(e==0)ex[i]++;s.append("  "+sets[i]+"="+g);}
   System.out.println(s);}
  for(int i=0;i<7;i++)System.out.printf("%s: exact %d/%d, total error %d of %d%n",sets[i],ex[i],N,err[i],i<4?33*N:0);
 System.out.println("teach: not exact "+bad+"/"+N);}}
