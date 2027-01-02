package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.*;
import com.creatorcommerce.platform.campaign.dto.NegotiationResponses.*;
import com.creatorcommerce.platform.campaign.repository.*;
import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.util.*;
import static com.creatorcommerce.platform.campaign.service.NegotiationPolicy.*;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class NegotiationQueryService {
    private final NegotiationPolicy policy;
    private final NegotiationRepository negotiations;
    private final NegotiationQueryRepository queries;
    private final OfferVersionRepository offers;
    private final CampaignPublicationTime clock;

    public NegotiationQueryService(NegotiationPolicy policy, NegotiationRepository negotiations,
                                   NegotiationQueryRepository queries, OfferVersionRepository offers,
                                   CampaignPublicationTime clock) {
        this.policy=policy;
        this.negotiations=negotiations;
        this.queries=queries;
        this.offers=offers;
        this.clock=clock;
    }

    private static <T> Page<T> page(List<T> items, Window page, long total) {
        return new Page<>(items,page.page(),page.size(),total,Math.ceilDiv(total,page.size()));
    }

    public Page<Summary> list(boolean business, Window window) {
        var actor=policy.actor(business);
        var now=clock.submissionTime().instant();
        var rows=queries.list(actor,window);
        var current=offers.current(rows);
        var items=rows.stream().map(row -> {
            var v=present(row,row.current()==null ? null : current.get(row.current()),now);
            return new Summary(row.id(),row.binding().application(),row.binding().campaign(),row.status(),
                    row.applicationStatus(),row.current(),v==null?null:v.versionNumber(),v==null?null:v.state(),
                    row.created(),row.updated(),row.confirmed());
        }).toList();
        return page(items,window,queries.count(actor));
    }

    public Detail get(boolean business, UUID id) {
        var row=negotiations.find(policy.actor(business),null,id);
        return detail(row,row.current()==null?null:offers.get(id,row.current()),clock.submissionTime().instant());
    }

    public Page<Offer> history(boolean business, UUID id, Window window) {
        var row=negotiations.find(policy.actor(business),null,id);
        var now=clock.submissionTime().instant();
        var items=offers.history(id,window).stream().map(v -> present(row,v,now)).toList();
        return page(items,window,offers.count(id,window));
    }
}
