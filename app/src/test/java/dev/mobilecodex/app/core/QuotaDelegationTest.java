package dev.mobilecodex.app.core;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import static dev.mobilecodex.app.core.Json.obj;
public class QuotaDelegationTest {
    private QuotaDelegation.Peer peer(String id,String provider,double left){return new QuotaDelegation.Peer(id,provider,id+"-account",2,0,left,true);}
    @Test public void codexCannotDelegateToAnotherCodexEvenWhenItHasMoreQuota(){
        var source=peer("codex","codex",5);var second=peer("other-codex","codex",99);var claude=peer("review","claude",71);
        assertNull(QuotaDelegation.choose(source,List.of(second),Set.of(),10,false));
        assertNull(QuotaDelegation.choose(source,List.of(second),Set.of(),10,true));
        assertEquals(claude,QuotaDelegation.choose(source,List.of(second,claude),Set.of(),10,false));
    }
    @Test public void picksHighestFreshEligibleIdlePeerAndNeverEscalates(){
        var source=peer("claude","claude",3);
        var codex=peer("codex","codex",60);var gemini=peer("gemini","agy",80);
        var unknown=peer("unknown","agy",Double.NaN);
        var elevated=new QuotaDelegation.Peer("full","codex","a",3,0,99,true);
        var lenient=new QuotaDelegation.Peer("auto","agy","b",2,2,99,true);
        assertEquals(gemini,QuotaDelegation.choose(source,List.of(codex,unknown,elevated,lenient,gemini),Set.of(),10,false));
        assertEquals(codex,QuotaDelegation.choose(source,List.of(codex,gemini),Set.of("gemini"),10,false));
        assertNull(QuotaDelegation.choose(peer("claude","claude",Double.NaN),List.of(codex),Set.of(),10,false));
        assertEquals(codex,QuotaDelegation.choose(peer("claude","claude",Double.NaN),List.of(codex),Set.of(),10,true));
    }
    @Test public void staleOrResetQuotaIsUnknown(){
        long now=1_000_000;
        var rows=List.of(new UsageWidgetData.Limit("session",3,now+1000),new UsageWidgetData.Limit("week",77,0));
        assertEquals(3,QuotaDelegation.remaining(new UsageWidgetData("ready",now-1,rows),now),0);
        assertTrue(Double.isNaN(QuotaDelegation.remaining(new UsageWidgetData("ready",1,rows),now)));
        assertTrue(Double.isNaN(QuotaDelegation.remaining(new UsageWidgetData("ready",now,rows),now+1001)));
    }
    @Test public void recognizesExplicitQuotaFailuresNotOrdinaryErrors(){
        assertTrue(QuotaDelegation.quotaError("",obj("codexErrorInfo","usageLimitExceeded")));
        assertTrue(QuotaDelegation.quotaError("HTTP 429",null));
        assertFalse(QuotaDelegation.quotaError("connection timed out",null));
        assertFalse(QuotaDelegation.quotaError("",obj("codexErrorInfo","contextWindowExceeded")));
    }
}
