package com.creatorcommerce.platform.campaign.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests;
import com.creatorcommerce.platform.campaign.service.*;
import com.creatorcommerce.platform.common.exception.GlobalExceptionHandler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class NegotiationControllerTest {
    private final NegotiationService writes=mock(NegotiationService.class);
    private final NegotiationQueryService reads=mock(NegotiationQueryService.class);
    private final MockMvc mvc=MockMvcBuilders.standaloneSetup(new BusinessNegotiationController(writes,reads),
            new CreatorNegotiationController(writes,reads)).setControllerAdvice(new GlobalExceptionHandler()).build();
    private final String path="/api/business/campaigns/"+UUID.randomUUID()+"/applications/"+UUID.randomUUID()+"/negotiations";
    private static final String ITEM="{\"title\":\"Title\",\"description\":\"Text\"}";
    private static final String FORM="{\"amountMinor\":1,\"revisionLimit\":0,\"deliverables\":["+ITEM+"]}";

    @ParameterizedTest
    @ValueSource(strings={"0","-1","1.0","1e3","\"1\"","null","true","9223372036854775808","[]","{}"})
    void invalidMoney(String amount) throws Exception {
        reject(FORM.replace(":1,",":"+amount+","));
    }

    private void reject(String body) throws Exception {
        mvc.perform(post(path).contentType("application/json").content(body.getBytes(UTF_8)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid negotiation request"));
        verifyNoInteractions(writes);
    }

    @Test void strictSchema() throws Exception {
        for (var bad:List.of("null","[]","{}",FORM+"{}",FORM.replace(ITEM,"null"),FORM.replace(ITEM,""),
                FORM.replace(ITEM,String.join(",",Collections.nCopies(11,ITEM))),
                FORM.replace("Title"," "),FORM.replace("Text","\\u0000"),FORM.replace("Title","\\ud800"),
                FORM.replace("Text","a\\u0001b"),FORM.replace("\"title\":","\"title\":\"a\",\"title\":"),
                FORM.replace("\"title\":","\"userId\":null,\"title\":"),FORM.replace(":0,",":3,"),
                FORM.replace(":0,",":-1,"),FORM.replace("\"revisionLimit\":0,",""),
                FORM.replace("Title","a".repeat(201)),FORM.replace("Text","a".repeat(2001)))) reject(bad);
        for (var field:List.of("currency","userId","status","versionNumber","amountMinor","schemaVersion","expiresAt"))
            reject("{\""+field+"\":1,"+FORM.substring(1));
        reject("{\"note\":\""+"🙂".repeat(1001)+"\","+FORM.substring(1));
    }

    @Test void normalizedBoundaries() {
        var form=FORM.replace(ITEM,String.join(",",Collections.nCopies(10,ITEM))).replace(":0,",":2,")
                .replace("Title","🙂".repeat(200)).replace("Text","a".repeat(2000));
        var p=NegotiationRequests.proposal(form.getBytes(UTF_8),false);
        assertEquals(10,p.snapshot().deliverables().size());
        assertEquals(2,p.revisionLimit());
        for (var note:List.of("   "," a\\r\\nb\\rc\\t d ","🙂".repeat(1000))) {
            var s=NegotiationRequests.proposal(("{\"note\":\""+note+"\","+FORM.substring(1)).getBytes(UTF_8),false);
            assertEquals(note.isBlank()?null:note.startsWith(" ")?"a\nb\nc\t d":note,s.snapshot().note());
            assertEquals(s.snapshot(),NegotiationRequests.stored(s.snapshot().json()));
        }
    }

    @Test void invalidActionsAndParameters() throws Exception {
        String root="/api/creator/negotiations";
        String id=root+"/"+UUID.randomUUID();
        for(var suffix:List.of("accept","decline","offers")) {
            for(var bytes:List.of("{}".getBytes(UTF_8),new byte[]{(byte)0xff},new byte[65537])) {
                mvc.perform(post(id+"/"+suffix).contentType("application/json").content(bytes))
                        .andExpect(status().is(bytes.length>65536?413:400));
            }
        }
        for(var query:List.of("?page=1&beforeVersion=1","?size=0","?size=51","?page=501","?page=-1",
                "?size=1&size=2","?beforeVersion=0","?beforeVersion=3&beforeVersion=2","?beforeVersion=2147483648",
                "?page=١","?search=a")) mvc.perform(get(id+"/offers"+query)).andExpect(status().isBadRequest());
        for(var bad:List.of(root+"/1",root+"?beforeVersion=1",id+"?page=1"))
            mvc.perform(get(bad)).andExpect(status().isBadRequest());
        mvc.perform(post(path+"?x=1").contentType("application/json").content(FORM)).andExpect(status().isBadRequest());
        verifyNoInteractions(writes,reads);
    }
}
