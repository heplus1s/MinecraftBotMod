package dev.societybots.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.core.LightTaskOrders.Task.*;

class LightTaskOrdersTest {
    private static final String TARGET="observed-unit";
    private static final Map<LightTaskOrders.Task,String> WORDS=Map.of(CHOP,"去砍周围的树",GATHER,"去采集浆果",
            FOLLOW,"过来跟我走",RALLY,"在这里集合",FARM,"在这里种田",HAUL,"把箱子里的东西搬过去",STOP,"停工");
    private String json(LightTaskOrders.Task task) { return "{\"target\":\""+TARGET+"\",\"task\":\""+task.id()+"\"}"; }
    @Test void sevenStableIdsAndNaturalOwnerTasks() {
        assertEquals(List.of("chop","gather","follow","rally","farm","haul","stop"),LightTaskOrders.ids());
        WORDS.forEach((task,text)->assertEquals(Optional.of(task),LightTaskOrders.rules(text),text));
        assertEquals(Optional.of(CHOP),LightTaskOrders.rules("请帮我砍旁边的树吧！"));
        assertEquals(Optional.of(CHOP),LightTaskOrders.rules("去采集木头"));
    }
    @Test void strictValidJsonRequiresGroundedTaskAndObservedTarget() {
        WORDS.forEach((task,text)->assertEquals(Optional.of(task),LightTaskOrders.parse(json(task),TARGET,text)));
        assertTrue(LightTaskOrders.parse(json(CHOP),"invented-unit",WORDS.get(CHOP)).isEmpty());
        assertTrue(LightTaskOrders.parse(json(FARM),TARGET,WORDS.get(CHOP)).isEmpty());
    }
    @Test void malformedUnknownDuplicateAndExtraFieldsAreRejected() {
        for(String malformed:List.of("", "```json\n"+json(CHOP)+"\n```",json(CHOP)+" trailing",json(CHOP)+"{}",
                "{\"target\":\"observed-unit\",\"task\":\"mine\"}","{\"target\":\"observed-unit\",\"task\":\"CHOP\"}",
                "{\"target\":\"observed-unit\",\"task\":null}","{\"target\":\"observed-unit\",\"task\":4}",
                "{\"task\":\"chop\",\"target\":\"observed-unit\",\"task\":\"chop\"}",
                "{\"task\":\"chop\",\"target\":\"observed-unit\",\"site\":\"invented\"}","{'target':'observed-unit','task':'chop'}"))
            assertTrue(LightTaskOrders.parse(malformed,TARGET,WORDS.get(CHOP)).isEmpty(),malformed);
    }
    @Test void negationsQuestionsQuotesAndMixedTasksCannotBecomeOrders() {
        for(String text:List.of("不要砍树","不砍树","别停工","你去砍树吗","去砍树？","能不能跟我走", "工人说过停工",
                "举例：去砍树","如果去砍树","“停工”","『去砍树』","`停工`","去砍树再种田")) {
            assertTrue(LightTaskOrders.rules(text).isEmpty(),text);
            assertTrue(LightTaskOrders.parse(json(CHOP),TARGET,text).isEmpty(),text);
        }
    }
    @Test void unsupportedResourcesAndUnresolvedNamedSitesAreNeverSubstituted() {
        for(String text:List.of("去采集钻石","在东农田种小麦","把东西搬到一号仓库","在坐标123种田","去种胡萝卜"))
            assertTrue(LightTaskOrders.rules(text).isEmpty(),text);
    }
    @Test void oneRequestForEachOwnerUtteranceWithNoRetryAfterFailure() {
        var calls=new AtomicInteger();
        WORDS.forEach((task,text)->{
            int before=calls.get();
            var result=LightTaskOrders.request(text,TARGET,true,true,()->{ calls.incrementAndGet(); return CompletableFuture.completedFuture(json(task)); });
            assertEquals(Optional.of(task),result.join());
            assertEquals(before+1,calls.get());
        });
    }
    @Test void disabledAndUnauthorizedSpeechIssueZeroModelRequests() {
        var calls=new AtomicInteger();
        java.util.function.Supplier<CompletableFuture<String>> model=()->{calls.incrementAndGet();return CompletableFuture.completedFuture(json(CHOP));};
        assertEquals(Optional.of(CHOP),LightTaskOrders.request(WORDS.get(CHOP),TARGET,true,false,model).join());
        assertTrue(LightTaskOrders.request(WORDS.get(CHOP),TARGET,false,true,model).join().isEmpty());
        assertTrue(LightTaskOrders.request("不要砍树",TARGET,true,true,model).join().isEmpty());
        assertEquals(0,calls.get());
    }
    @Test void unavailableTimeoutBusyAndInvalidJsonFallBackWithoutSecondAttempt() {
        for(var error:List.of(new IllegalStateException("unreachable"),new TimeoutException(),new CancellationException("busy"))) {
            var calls=new AtomicInteger();
            var result=LightTaskOrders.request(WORDS.get(FOLLOW),TARGET,true,true,()->{
                calls.incrementAndGet();return CompletableFuture.failedFuture(error);
            }).join();
            assertEquals(Optional.of(FOLLOW),result); assertEquals(1,calls.get());
        }
        assertEquals(Optional.of(STOP),LightTaskOrders.request("停工",TARGET,true,true,()->CompletableFuture.completedFuture("invalid")).join());
        assertEquals(Optional.of(RALLY),LightTaskOrders.request(WORDS.get(RALLY),TARGET,true,true,()->{throw new IllegalStateException("busy");}).join());
    }
    @Test void stopReplacesCurrentTaskAndDelayedEarlierModelCannotRestartIt() {
        var state=new LightTaskOrders.State();
        state.assign(CHOP);
        long ticket=state.beginUtterance();
        var remote=new CompletableFuture<String>();
        var pending=LightTaskOrders.request(WORDS.get(FOLLOW),TARGET,true,true,()->remote);
        var applied=pending.thenApply(task->{
            if(state.revision()!=ticket) return false;
            task.ifPresent(state::assign); return true;
        });
        state.assign(STOP);
        assertEquals(STOP,state.active());
        remote.complete(json(FOLLOW));
        assertFalse(applied.join());
        assertEquals(STOP,state.active());
        state.cancel();
        assertNull(state.active());
    }
}
