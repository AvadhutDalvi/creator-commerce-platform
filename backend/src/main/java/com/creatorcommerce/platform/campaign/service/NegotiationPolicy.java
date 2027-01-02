package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests;
import com.creatorcommerce.platform.campaign.dto.NegotiationResponses.*;
import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;
import com.creatorcommerce.platform.campaign.repository.OfferVersionRepository.Version;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

@Component
public class NegotiationPolicy {
    private final CampaignActorResolver owners;
    private final CampaignCreatorResolver creators;
    public NegotiationPolicy(CampaignActorResolver owners, CampaignCreatorResolver creators) {
        this.owners = owners;
        this.creators = creators;
    }

    public Actor actor(boolean business) {
        if (business) {
            var owner = owners.resolve();
            return new Actor(true,owner.user().getId(),owner.profile().getId());
        }
        var creator = creators.resolve();
        return new Actor(false,creator.userId(),creator.profileId());
    }

    public static void require(boolean condition, String message) {
        if (!condition) throw new ResourceConflictException(message);
    }

    public static void limits(Row row, long slots, BigInteger used, long amount) {
        require(slots < row.capacity(),"Campaign creator capacity reached");
        require(used.add(BigInteger.valueOf(amount)).compareTo(BigInteger.valueOf(row.budget()))<=0,
                "Campaign budget exceeded");
    }

    public static OffsetDateTime expires(OffsetDateTime now) {
        return now.atZoneSameInstant(ZoneId.of("Asia/Kolkata")).plusDays(7).toInstant().atOffset(ZoneOffset.UTC);
    }

    public static void turn(Version offer, UUID actor, OffsetDateTime now, boolean accept) {
        boolean expired = !now.isBefore(offer.expiry());
        require(!accept || !expired,"Offer has expired");
        require(expired || !actor.equals(offer.author()),"Offer action is not permitted");
    }

    public static int next(int current) {
        require(current<Integer.MAX_VALUE,"Offer version limit reached");
        return current+1;
    }

    static boolean timely(Version v, OffsetDateTime decision) {
        return v.proposer() && !v.proposerAt().isBefore(v.created())
                && !v.proposerAt().isAfter(decision) && v.proposerAt().isBefore(v.expiry());
    }

    private static boolean validAmount(Row row, Version v) {
        return "INR".equals(v.currency()) && v.amount()>0 && v.amount()<=row.budget();
    }

    public static void validCurrent(Row row, Version v) {
        require(v.latest() && v.proposer() && v.assents()==1 && v.standard() && validAmount(row,v) && v.expiry().isAfter(v.created())
                && NegotiationRequests.stored(v.snapshot())!=null,"Negotiation is no longer eligible");
    }

    public static Offer present(Row row, Version v, OffsetDateTime now) {
        if (v==null) return null;
        var terms = v.standard() ? NegotiationRequests.stored(v.snapshot()) : null;
        String role = v.author().equals(row.binding().owner()) ? "BUSINESS_OWNER" :
                v.author().equals(row.binding().creatorUser()) ? "CREATOR" : null;
        String state = "HISTORICAL";
        if (terms!=null && role!=null && row.consistent() && validAmount(row,v) && timely(v,now)) {
            if (!v.id().equals(row.current()) && !v.latest()) state="SUPERSEDED";
            else if (v.id().equals(row.current()) && v.latest()) {
                if ("NEGOTIATING".equals(row.status()) && "PENDING".equals(row.applicationStatus())
                        && row.confirmed()==null && v.assents()==1 && v.proposer())
                    state=now.isBefore(v.expiry()) ? "CURRENT":"EXPIRED";
                if ("CANCELLED".equals(row.status()) && v.assents()==1 && timely(v,row.updated())) state="DECLINED";
                if (Set.of("CONFIRMED","IN_PROGRESS","COMPLETED").contains(row.status())
                        && row.confirmed()!=null && !row.confirmed().isAfter(now) && !row.confirmed().isBefore(v.created())
                        && row.confirmed().isBefore(v.expiry()) && v.assents()==2 && v.proposer()
                        && "ACCEPTED".equals(row.applicationStatus())) state="AGREED";
            }
        }
        return new Offer(v.id(),v.number(),v.parent(),role,terms==null?null:v.amount(),terms==null?null:v.currency(),
                terms==null?null:terms.deliverables(),terms==null?null:v.revisions(),terms==null?null:terms.note(),
                state,v.created(),v.expiry());
    }

    public static Detail detail(Row row, Version v, OffsetDateTime now) {
        return new Detail(row.id(),row.binding().application(),row.binding().campaign(),row.status(),
                row.applicationStatus(),present(row,v,now),row.confirmed(),row.created(),row.updated());
    }
}
