package com.inventory.model; import java.math.BigDecimal;
public record Product(long id,String sku,String name,String category,BigDecimal unitPrice,int stockQuantity,int reorderThreshold,int version){public Product withStock(int s,int v){return new Product(id,sku,name,category,unitPrice,s,reorderThreshold,v);}}
