package com.inventory.benchmark;
import java.sql.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;
/** Real 64-thread CAS hammer. Args: url user password productId attemptsPerThread. */
public final class BenchmarkRunner{
 public static void main(String[] a)throws Exception{
  if(a.length<5){System.err.println("Usage: BenchmarkRunner <url> <user> <password> <productId> <attemptsPerThread>");return;}
  String url=a[0],user=a[1],pass=a[2];long id=Long.parseLong(a[3]);int n=Integer.parseInt(a[4]);int threads=64;
  AtomicLong attempts=new AtomicLong(),success=new AtomicLong(),conflicts=new AtomicLong(),retries=new AtomicLong(),rollbacks=new AtomicLong();
  ExecutorService ex=Executors.newFixedThreadPool(threads);CountDownLatch start=new CountDownLatch(1),done=new CountDownLatch(threads);long begin=System.nanoTime();
  for(int i=0;i<threads;i++)ex.execute(()->{try{start.await();runWorker(url,user,pass,id,n,attempts,success,conflicts,retries,rollbacks);}catch(Exception e){rollbacks.incrementAndGet();}finally{done.countDown();}});
  start.countDown();done.await();ex.shutdown();long ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin);
  System.out.printf("attempts=%d successes=%d optimisticConflicts=%d retries=%d rollbacks=%d elapsedMs=%d throughput=%.2f%n",attempts.get(),success.get(),conflicts.get(),retries.get(),rollbacks.get(),ms,ms==0?0:success.get()*1000.0/ms);
 }
 private static void runWorker(String url,String user,String pass,long id,int n,AtomicLong attempts,AtomicLong success,AtomicLong conflicts,AtomicLong retries,AtomicLong rollbacks)throws SQLException{
  try(Connection c=DriverManager.getConnection(url,user,pass)){
   for(int j=0;j<n;j++){
    boolean finished=false;
    for(int k=0;k<3&&!finished;k++){
     attempts.incrementAndGet();
     try(PreparedStatement q=c.prepareStatement("SELECT version FROM products WHERE id=?")){
      q.setLong(1,id);
      try(ResultSet r=q.executeQuery()){
       if(!r.next()) break;
       int v=r.getInt(1);
       try(PreparedStatement u=c.prepareStatement("UPDATE products SET stock_quantity=stock_quantity+1,version=version+1 WHERE id=? AND version=?")){
        u.setLong(1,id);u.setInt(2,v);
        if(u.executeUpdate()==1){success.incrementAndGet();finished=true;}else{conflicts.incrementAndGet();if(k<2)retries.incrementAndGet();}
       }
      }
     }
    }
   }
  }
 }
}
