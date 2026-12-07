package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EmployeeBatchTest {
    @Test void everyCommandAppliesToTheAuthorizedSetAndKeepsInspectableState() {
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),foreign=UUID.randomUUID(),missing=UUID.randomUUID();
        var ids=new LinkedHashSet<>(List.of(a,b,foreign,missing));
        for(var command:EmployeeBatch.Command.values()) {
            var state=new HashMap<UUID,EmployeeBatch.Request>();
            var request=new EmployeeBatch.Request(command,ids,"北田","粮仓","小麦");
            var result=EmployeeBatch.execute(request,new EmployeeBatch.Port() {
                public boolean authorized(UUID id) { return id.equals(a)||id.equals(b); }
                public boolean apply(UUID id,EmployeeBatch.Request value) { state.put(id,value); return true; }
            });
            assertEquals(2,result.applied()); assertEquals(2,result.skipped()); assertEquals(0,result.failed());
            assertEquals(command,result.command()); assertEquals(Set.of(a,b),state.keySet());
            assertEquals("北田",state.get(a).site()); assertEquals(command,state.get(b).command());
            assertEquals(EmployeeBatch.Outcome.SKIPPED,result.outcomes().get(missing));
        }
    }
    @Test void failuresDoNotStarveLaterEmployeesAndSnapshotsCannotBeMutated() {
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(); var ids=new LinkedHashSet<>(List.of(a,b,c));
        var request=new EmployeeBatch.Request(EmployeeBatch.Command.RECALL,ids,"","",""); ids.clear();
        var result=EmployeeBatch.execute(request,new EmployeeBatch.Port() {
            public boolean authorized(UUID id) { return true; }
            public boolean apply(UUID id,EmployeeBatch.Request value) { if(id.equals(a)) throw new IllegalStateException(); return id.equals(c); }
        });
        assertEquals(1,result.applied()); assertEquals(2,result.failed()); assertEquals(3,result.outcomes().size());
        assertThrows(UnsupportedOperationException.class,()->request.employees().clear());
        assertThrows(UnsupportedOperationException.class,()->result.outcomes().clear());
        assertThrows(IllegalArgumentException.class,()->new EmployeeBatch.Request(EmployeeBatch.Command.STOP,Set.of(),"","",""));
    }
}
