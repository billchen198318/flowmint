package org.qifu.fm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.qifu.fm.dto.command.FmProcessStartCatalogRequest;
import org.qifu.fm.dto.command.FmProcessStartLoadRequest;
import org.qifu.fm.dto.command.FmProcessSubmitRequest;
import org.qifu.fm.dto.external.FmExternalRequestSubmitRequest;
import org.qifu.fm.dto.view.FmRequestTrackView;

import tools.jackson.databind.ObjectMapper;

class FmProcessAccountContractTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void internalStartAcceptsPreviousAndCurrentOwnerKeys() {
        for (String key : new String[]{"ownerAccount", "applicantAccount"}) {
            String json = """
                    {"%s":"alice"}
                    """.formatted(key);
            assertEquals("alice", mapper.readValue(json, FmProcessStartCatalogRequest.class).ownerAccount());
            assertEquals("alice", mapper.readValue(json, FmProcessStartLoadRequest.class).ownerAccount());
            assertEquals("alice", mapper.readValue(json, FmProcessSubmitRequest.class).ownerAccount());
        }
    }

    @Test
    void trackingKeepsOwnerAndInitiatorDistinct() {
        var view = new FmRequestTrackView("id", null, null, null, null, "alice", "bob",
                "RUNNING", null, null, null);
        var json = mapper.readTree(mapper.writeValueAsString(view));
        assertEquals("alice", json.get("ownerAccount").asString());
        assertEquals("bob", json.get("initiatorAccount").asString());
        assertFalse(json.has("starterAccount"));
        assertFalse(json.has("applicantAccount"));
    }

    @Test
    void externalSubmissionPreservesApplicantKey() {
        var request = mapper.readValue("""
                {"initiatorAccount":"bob","applicantAccount":"alice"}
                """, FmExternalRequestSubmitRequest.class);
        assertEquals("alice", request.applicantAccount());
        assertEquals("bob", request.initiatorAccount());
    }
}
