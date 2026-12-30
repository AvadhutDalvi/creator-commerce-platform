package com.creatorcommerce.platform.campaign.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class CampaignV18MigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withPassword(UUID.randomUUID().toString());
    private Flyway latest;
    private JdbcTemplate db;

    @BeforeEach
    void isolate() {
        String schema = "c4_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        source.setSchema(schema);
        db = new JdbcTemplate(source);
        latest = Flyway.configure().dataSource(source).schemas(schema).load();
        assertEquals(17, db.queryForObject("select current_setting('server_version_num')::int/10000", Integer.class));
    }

    @Test
    void upgrade() {
        Flyway.configure().dataSource(db.getDataSource()).schemas(latest.getConfiguration().getSchemas())
                .target("17").load().migrate();
        db.execute("""
                insert into users(full_name,email,password_hash,role)
                select n,n||'@example.test','unused',case when n='C' then 'CREATOR' else 'BUSINESS_OWNER' end
                from unnest(array['A','B','C']) n;
                insert into business_profiles(user_id,business_name) select id,full_name from users where role='BUSINESS_OWNER';
                insert into creator_profiles(user_id,username) select id,'creator' from users where role='CREATOR';
                """);
        db.execute("""
                insert into campaigns(business_profile_id,title,description,category,category_id,budget_minor,
                                      currency,max_creators,start_date,end_date)
                select b.id,'old','legacy',k.name,k.id,100,'INR',1,current_date,current_date
                from business_profiles b cross join categories k where b.business_name='A' limit 1;
                insert into applications(campaign_id,creator_profile_id,proposal_message,proposed_amount_minor,currency)
                select c.id,p.id,repeat('x',5000),100,'INR' from campaigns c cross join creator_profiles p;
                insert into collaborations(application_id,creator_profile_id,business_profile_id)
                select a.id,a.creator_profile_id,c.business_profile_id from applications a join campaigns c on c.id=a.campaign_id
                """);
        String rows = """
                select row_to_json(a)::text, row_to_json(b)::text from applications a
                join collaborations b on (b.application_id,b.creator_profile_id)=(a.id,a.creator_profile_id)
                """;
        var before = db.queryForList(rows);
        assertEquals(1, before.size());
        String indexes = "select indexdef from pg_indexes where schemaname=current_schema() and tablename='applications' order by indexname";
        var original = db.queryForList(indexes, String.class);
        assertEquals(5, original.size());
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("update applications set currency=null,proposed_amount_minor=null"));
        assertEquals(1, latest.migrate().migrationsExecuted);
        assertEquals(before, db.queryForList(rows));
        assertEquals(original, db.queryForList(indexes, String.class));
        for (String change : new String[]{"currency=null", "proposed_amount_minor=null", "proposed_amount_minor=0",
                "proposed_amount_minor=-1", "campaign_id=gen_random_uuid()", "creator_profile_id=gen_random_uuid()"}) {
            assertThrows(DataIntegrityViolationException.class, () -> db.update("update applications set " + change));
        }
        assertThrows(DataIntegrityViolationException.class, () -> db.update("delete from applications"));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("""
                insert into applications(campaign_id,creator_profile_id) select campaign_id,creator_profile_id from applications
                """));
        assertEquals(before, db.queryForList(rows));
        assertEquals(1, db.update("update applications set currency=null,proposed_amount_minor=null"));
        latest.validate();
        assertEquals(0, latest.migrate().migrationsExecuted);
    }

    @Test
    void fresh() {
        assertEquals(18, latest.migrate().migrationsExecuted);
        latest.validate();
        assertEquals("18", latest.info().current().getVersion().toString());
        assertEquals(0, latest.migrate().migrationsExecuted);
    }
}
