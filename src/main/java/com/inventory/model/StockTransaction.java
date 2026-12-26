package com.inventory.model; import java.time.Instant;
public record StockTransaction(long id,long productId,int changeAmount,int oldStock,int newStock,String reason,String actor,String idempotencyKey,Instant createdAt){}
