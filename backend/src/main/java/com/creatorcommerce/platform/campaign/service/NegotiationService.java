package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.*;
import com.creatorcommerce.platform.campaign.dto.NegotiationResponses.*;
import com.creatorcommerce.platform.campaign.repository.*;
import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;
import com.creatorcommerce.platform.campaign.repository.OfferVersionRepository.Version;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.*;
import static com.creatorcommerce.platform.campaign.service.NegotiationPolicy.*;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime.SubmissionTime;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;

@Service
@Transactional(isolation=Isolation.READ_COMMITTED, readOnly=false)
public class NegotiationService {
    private final NegotiationRepository negotiations;
    private final OfferVersionRepository offers;
    private final CampaignCommitmentRepository commitments;
    private final NegotiationAudit audit;
    private final NegotiationPolicy policy;
    private final CampaignPublicationTime clock;

    public NegotiationService(NegotiationRepository negotiations, OfferVersionRepository offers,
                              CampaignCommitmentRepository commitments, NegotiationAudit audit,
                              NegotiationPolicy policy, CampaignPublicationTime clock) {
        this.negotiations=negotiations;
        this.offers=offers;
        this.commitments=commitments;
        this.audit=audit;
        this.policy=policy;
        this.clock=clock;
    }

    private void eligible(Row row, SubmissionTime time, boolean initial) {
        boolean visible = negotiations.visible(row.binding().campaign(),time.businessDate());
        if (initial && !visible) throw new ResourceNotFoundException("Campaign not found");
        require(visible,"Campaign is no longer eligible");
        require(row.eligibleParticipants(),"Negotiation is no longer eligible");
    }

    private UUID propose(Actor actor, Row row, UUID id, int number, Proposal proposal, SubmissionTime time) {
        if (proposal.amountMinor()>row.budget()) throw NegotiationRequests.invalid();
        var now=time.instant();
        var offer=offers.insert(id,actor.user(),number,proposal,now,expires(now));
        offers.assent(offer,actor.user(),now);
        negotiations.advance(id,row.current(),offer,now);
        return offer;
    }

    public Detail initiate(UUID campaign, UUID application, Proposal proposal) {
        var actor=policy.actor(true);
        var row=negotiations.lock(actor,campaign,application);
        var time=clock.submissionTime();
        eligible(row,time,true);
        require(row.id()==null,"Negotiation already exists");
        require("PENDING".equals(row.applicationStatus()),"Application is not pending");
        if (proposal.expectedCurrentOfferId()!=null || proposal.amountMinor()>row.budget()) throw NegotiationRequests.invalid();
        var id=negotiations.create(row.binding(),time.instant());
        var offer=propose(actor,row,id,1,proposal,time);
        audit.record(actor.user(),"NEGOTIATION_INITIATED",id,
                Map.of("applicationId",application,"offerVersionId",offer,"versionNumber",1),time.instant());
        return detail(negotiations.find(actor,null,id),offers.get(id,offer),time.instant());
    }

    private Version current(Row row, UUID expected, SubmissionTime time) {
        var v=offers.get(row.id(),expected);
        require("NEGOTIATING".equals(row.status()) && row.confirmed()==null,"Negotiation is no longer open");
        require("PENDING".equals(row.applicationStatus()),"Application is not pending");
        require(expected.equals(row.current()) && v.latest(),"Current offer has changed");
        require(row.consistent() && v.assents()==1 && timely(v,time.instant()),"Negotiation is no longer eligible");
        return v;
    }

    private void active(Row row, Version offer, SubmissionTime time) {
        eligible(row,time,false);
        validCurrent(row,offer);
    }

    public Offer counter(boolean business, UUID id, Proposal proposal) {
        var actor=policy.actor(business);
        var row=negotiations.lock(actor,null,id);
        var time=clock.submissionTime();
        var v=current(row,proposal.expectedCurrentOfferId(),time);
        active(row,v,time);
        turn(v,actor.user(),time.instant(),false);
        int number=next(v.number());
        var offer=propose(actor,row,id,number,proposal,time);
        audit.record(actor.user(),"NEGOTIATION_OFFER_CREATED",offer,
                Map.of("collaborationId",id,"parentOfferId",v.id(),"versionNumber",number),time.instant());
        return present(negotiations.find(actor,null,id),offers.get(id,offer),time.instant());
    }

    public Detail accept(boolean business, UUID id, UUID expected) {
        var actor=policy.actor(business);
        var row=negotiations.lock(actor,null,id);
        var time=clock.submissionTime();
        var v=current(row,expected,time);
        turn(v,actor.user(),time.instant(),true);
        active(row,v,time);
        commitments.check(row,v);
        offers.assent(v.id(),actor.user(),time.instant());
        offers.verify(v.id(),v.author(),actor.user());
        negotiations.finish(row,true,time.instant());
        audit.record(actor.user(),"COLLABORATION_CONFIRMED",id,Map.of("applicationId",row.binding().application(),
                "offerVersionId",v.id(),"versionNumber",v.number(),"status","CONFIRMED"),time.instant());
        return detail(negotiations.find(actor,null,id),offers.get(id,expected),time.instant());
    }

    public Detail decline(boolean business, UUID id, UUID expected) {
        var actor=policy.actor(business);
        var row=negotiations.lock(actor,null,id);
        var time=clock.submissionTime();
        var v=current(row,expected,time);
        var now=time.instant();
        negotiations.finish(row,false,now);
        audit.record(actor.user(),"NEGOTIATION_DECLINED",id,Map.of("currentOfferId",v.id(),"status","CANCELLED"),now);
        return detail(negotiations.find(actor,null,id),v,now);
    }
}
