package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.Window;
import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;

import static com.creatorcommerce.platform.campaign.repository.NegotiationRepository.*;

@Repository
public class NegotiationQueryRepository {
    private final JdbcTemplate db;
    public NegotiationQueryRepository(JdbcTemplate db) { this.db = db; }

    private String owned(Actor actor) {
        return FROM+scope(actor)+" AND n.id IS NOT NULL ";
    }

    public List<Row> list(Actor actor, Window page) {
        return db.query(FIELDS+owned(actor)+"ORDER BY n.updated_at DESC,n.id DESC LIMIT ? OFFSET ?",
                NegotiationRepository::map,actor.profile(),actor.user(),page.size(),page.offset());
    }

    public long count(Actor actor) {
        return db.queryForObject("SELECT count(*) "+owned(actor),Long.class,actor.profile(),actor.user());
    }
}
