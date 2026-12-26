package com.inventory.config;
import java.io.*;import java.nio.file.*;import java.util.*;
public record AppConfig(String dbUrl,String dbUser,String dbPassword,int poolMaxSize,int serverPort,String writeToken,long leakWarnMs,int maxBodyBytes,int maxPageSize,int migrationLockTimeoutSeconds){
 public static AppConfig load(){Properties p=new Properties();try(InputStream in=AppConfig.class.getClassLoader().getResourceAsStream("config.properties")){if(in!=null)p.load(in);}catch(IOException e){throw new IllegalStateException(e);}return new AppConfig(v(p,"DB_URL","jdbc:mysql://localhost:3306/inventory"),v(p,"DB_USER","inventory"),v(p,"DB_PASSWORD",""),i(p,"POOL_MAX_SIZE",16),i(p,"SERVER_PORT",8080),v(p,"API_WRITE_TOKEN",""),i(p,"LEAK_WARN_THRESHOLD_MS",10000),i(p,"MAX_BODY_BYTES",1048576),i(p,"MAX_PAGE_SIZE",100),i(p,"MIGRATION_LOCK_TIMEOUT_SECONDS",30));}
 private static String v(Properties p,String k,String d){return System.getenv().getOrDefault(k,p.getProperty(k,d));}private static int i(Properties p,String k,int d){try{return Integer.parseInt(v(p,k,""+d));}catch(NumberFormatException e){return d;}}
}
