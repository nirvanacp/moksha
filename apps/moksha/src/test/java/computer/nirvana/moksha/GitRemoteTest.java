package computer.nirvana.moksha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class GitRemoteTest {
    private static final String A = "af94e3fe20781ed386a50534c0890fafdabdeb4c";
    private static final String B = "cd0ffc38ef4e3943133811e9726f1d77b9eccbfb";
    private static final String T = "45f345268032f56b7996a56fcbd01fdedf2c9780";

    private static String pkt(String text) {
        return String.format("%04x", text.getBytes(StandardCharsets.UTF_8).length + 4) + text;
    }

    private static GitRemote.Refs parse(String body) throws IOException {
        return GitRemote.parse(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void readsBranchesTagsAndDefaultBranch() throws IOException {
        GitRemote.Refs refs = parse(pkt("# service=git-upload-pack\n") + "0000"
                + pkt(A + " HEAD\0multi_ack side-band-64k symref=HEAD:refs/heads/develop agent=git/2\n")
                + pkt(A + " refs/heads/develop\n")
                + pkt(B + " refs/heads/main\n")
                + pkt(A + " refs/pull/2/head\n")
                + pkt(T + " refs/tags/sample-hn/v0.1.0\n")
                + pkt(B + " refs/tags/sample-hn/v0.1.0^{}\n")
                + "0000");
        assertEquals("develop", refs.defaultBranch);
        assertEquals(2, refs.branches.size());
        assertEquals(A, refs.branches.get("develop"));
        assertEquals(B, refs.branches.get("main"));
        assertEquals(1, refs.tags.size());
        assertEquals(T, refs.tags.get("sample-hn/v0.1.0"));
    }

    @Test
    public void readsAnEmptyRepository() throws IOException {
        String zero = "0000000000000000000000000000000000000000";
        GitRemote.Refs refs = parse(pkt("# service=git-upload-pack\n") + "0000"
                + pkt(zero + " capabilities^{}\0report-status object-format=sha1\n") + "0000");
        assertNull(refs.defaultBranch);
        assertTrue(refs.branches.isEmpty());
        assertTrue(refs.tags.isEmpty());
    }

    @Test
    public void refusesAnythingElse() {
        assertThrows(IOException.class, () -> parse("<!DOCTYPE html><html></html>"));
        assertThrows(IOException.class, () -> parse(pkt("not a ref line\n") + "0000"));
        assertThrows(IOException.class, () -> parse(pkt(A + " refs/heads/main\n")));
    }
}
