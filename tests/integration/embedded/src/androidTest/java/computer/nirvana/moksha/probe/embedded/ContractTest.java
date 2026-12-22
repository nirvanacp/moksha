package computer.nirvana.moksha.probe.embedded;

import computer.nirvana.moksha.contracts.Bounds;
import computer.nirvana.moksha.contracts.Lookup;
import computer.nirvana.moksha.contracts.Operation;
import computer.nirvana.moksha.contracts.Present;
import computer.nirvana.moksha.contracts.Stored;
import computer.nirvana.moksha.contracts.Versions;
import org.junit.Test;
import static org.junit.Assert.*;

public class ContractTest {
    @Test public void generatedModelsFromJava() {
        assertEquals(1, Versions.SDK_CONTRACT);
        assertEquals("observe", Operation.observe.name());
        Bounds range = new Bounds(2, 8);
        assertEquals(6, range.getEnd() - range.getStart());
        assertEquals("9007199254740993", new Lookup("9007199254740993").getSubmissionId());
        Stored absent = new Stored(null, null);
        Stored cleared = new Stored(null, new Present<>(null));
        assertNull(absent.getValue());
        assertNotNull(cleared.getValue());
        assertNull(cleared.getValue().getValue());
    }
}
