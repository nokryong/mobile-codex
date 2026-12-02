package dev.mobilecodex.app.core;

import org.json.JSONObject;
import java.util.*;
import java.util.regex.Pattern;

/** One-hop, cross-provider handoff. Never selects or switches a different account. */
public final class QuotaDelegation {
    private QuotaDelegation(){}
    public static final long MAX_AGE_MS=5*60*1000L;
    public record Peer(String id,String provider,String accountKey,int access,int approval,double remaining,boolean available) {}
    private static final Set<String> PROVIDERS=Set.of("codex","claude","agy");
    private static final Pattern LIMIT=Pattern.compile("usage[ _-]+limit|rate[ _-]?limit|quota|resource[_ ]exhausted|\\b429\\b|(?:hit|reached) your (?:(?:usage|\\d+[- ]hour|weekly|daily|session) )?limit|사용 한도|한도(?:를|에) (?:초과|도달)",Pattern.CASE_INSENSITIVE);
    public static double remaining(UsageWidgetData data,long now){
        if(data==null||!"ready".equals(data.status())||data.updatedAt()<=0||data.updatedAt()>now||now-data.updatedAt()>MAX_AGE_MS||data.limits().isEmpty())return Double.NaN;
        if(data.current(now).size()!=data.limits().size())return Double.NaN;
        return data.current(now).stream().mapToDouble(UsageWidgetData.Limit::remaining).min().orElse(Double.NaN);
    }
    public static boolean quotaError(String message,JSONObject error){
        if(error!=null){
            if(error.optInt("httpStatus",-1)==429||error.optInt("statusCode",-1)==429||error.optInt("code",-1)==429)return true;
            Object info=error.opt("codexErrorInfo");
            if("usageLimitExceeded".equals(info)||info instanceof JSONObject value&&value.has("usageLimitExceeded"))return true;
            message=error.optString("message",message==null?"":message);
        }
        return message!=null&&LIMIT.matcher(message.substring(0,Math.min(message.length(),2000))).find();
    }
    public static Peer choose(Peer source,List<Peer> peers,Set<String> excluded,int threshold,boolean exhausted){
        if(source==null||!PROVIDERS.contains(source.provider())||threshold<1||threshold>50)return null;
        if(!exhausted&&(!Double.isFinite(source.remaining())||source.remaining()>threshold))return null;
        Peer best=null;
        for(Peer peer:peers){
            if(peer==null||!PROVIDERS.contains(peer.provider())||peer.provider().equals(source.provider())||peer.id().equals(source.id())
                ||!peer.available()||excluded.contains(peer.id())||peer.access()>source.access()||peer.approval()>source.approval()
                ||peer.access()>2||!Double.isFinite(peer.remaining())||peer.remaining()<=threshold)continue;
            if(best==null||peer.remaining()>best.remaining())best=peer;
        }
        return best;
    }
}
