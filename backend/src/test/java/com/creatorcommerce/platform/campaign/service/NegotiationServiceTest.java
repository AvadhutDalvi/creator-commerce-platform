package com.creatorcommerce.platform.campaign.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

import com.creatorcommerce.platform.campaign.repository.*;
import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;
import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.*;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import static org.mockito.Mockito.*;

class NegotiationServiceTest {
    private final NegotiationRepository db=mock(NegotiationRepository.class);
    private final NegotiationPolicy policy=mock(NegotiationPolicy.class);
    private final OfferVersionRepository offers=mock(OfferVersionRepository.class);
    private final NegotiationAudit audit=mock(NegotiationAudit.class);
    private final CampaignCommitmentRepository commitments=mock(CampaignCommitmentRepository.class);
    private final NegotiationService service=new NegotiationService(db,offers,commitments,audit,policy,new CampaignPublicationTime());

    @ParameterizedTest
    @ValueSource(strings={"ACCEPTED","WITHDRAWN","REJECTED","PENDING"})
    void noWritesForInvalidInitiation(String status) {
        var actor=new Actor(true,UUID.randomUUID(),UUID.randomUUID());
        var id=UUID.randomUUID();
        var k=new Binding(UUID.randomUUID(),id,UUID.randomUUID(),actor.profile(),UUID.randomUUID(),actor.user());
        when(policy.actor(true)).thenReturn(actor);
        when(db.lock(actor,k.campaign(),id)).thenReturn(new Row(k,status,null,null,null,null,null,null,10,1,true,false));
        when(db.visible(eq(k.campaign()),any())).thenReturn(true);
        var p=new Proposal(null,11,1,new Snapshot(1,List.of(new Item("Title","Text")),null));
        if (status.equals("PENDING")) assertThrows(IllegalArgumentException.class,()->service.initiate(k.campaign(),id,p));
        else assertThrows(ResourceConflictException.class,()->service.initiate(k.campaign(),id,p));
        verify(db,never()).create(any(),any());
        verifyNoInteractions(offers,audit,commitments);
    }
}
