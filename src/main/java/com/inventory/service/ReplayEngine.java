package com.inventory.service;
import com.inventory.model.*;import java.util.*;
public final class ReplayEngine { private ReplayEngine(){}
 public static ReplayResult replay(int current,List<StockTransaction> history){int stock=current;List<String> steps=new ArrayList<>();StockTransaction prev=null;for(StockTransaction t:history){try{if(Math.subtractExact(t.newStock(),t.oldStock())!=t.changeAmount())throw new ServiceExceptions.AuditHistoryInconsistentException("Audit invariant failed for "+t.id());if(prev!=null&&prev.oldStock()!=t.newStock())throw new ServiceExceptions.AuditHistoryInconsistentException("Audit chain discontinuity at "+t.id());stock=Math.subtractExact(stock,t.changeAmount());steps.add("reverse tx "+t.id()+": "+(stock+t.changeAmount())+" - ("+t.changeAmount()+") = "+stock);prev=t;}catch(ArithmeticException e){throw new ServiceExceptions.AuditHistoryInconsistentException("Integer overflow in audit history");}}return new ReplayResult(stock,List.copyOf(steps));}
}
