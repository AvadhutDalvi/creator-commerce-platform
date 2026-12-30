package com.creatorcommerce.platform.campaign.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class CampaignV17MigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withPassword(UUID.randomUUID().toString());
    private Flyway latest;
    private JdbcTemplate db;

    @BeforeEach
    void isolate() {
        String schema = "c1_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        source.setSchema(schema);
        db = new JdbcTemplate(source);
        latest = Flyway.configure().dataSource(source).schemas(schema).target("17").load();
        assertEquals(17, db.queryForObject("select current_setting('server_version_num')::int/10000", Integer.class));
    }

    private void legacy() {
        Flyway.configure().dataSource(db.getDataSource()).schemas(latest.getConfiguration().getSchemas())
                .target("16").load().migrate();
        db.execute("""
                insert into users(full_name,email,password_hash,role)
                select n,n||'@example.test','unused',case when n='C' then 'CREATOR' else 'BUSINESS_OWNER' end
                from unnest(array['A','B','C']) n;
                insert into business_profiles(user_id,business_name) select id,full_name from users where role='BUSINESS_OWNER';
                insert into creator_profiles(user_id,username) select id,'creator' from users where role='CREATOR';
                """);
    }

    private UUID add(String label) {
        return db.queryForObject("""
                insert into campaigns(business_profile_id,title,description,category,budget_minor,currency,max_creators,
                                      start_date,end_date,status,published_at)
                select id,'old','legacy',?,1000000001,'USD',101,current_date,current_date,'PUBLISHED',now()
                from business_profiles where business_name='A' returning id
                """, UUID.class, label);
    }

    @Test
    void freshInstall() {
        assertEquals(17, latest.migrate().migrationsExecuted);
        latest.validate();
        assertTrue(db.queryForObject("""
                select exists(select from pg_indexes where schemaname=current_schema()
                and indexdef like '%(business_profile_id, created_at DESC, id DESC)%')
                """, Boolean.class));
    }

    @Test
    void upgradePreservesLegacyRowsRelationshipsAndOwnershipGuards() {
        legacy();
        UUID id = add(" \tFASHION & beauty  ");
        add(" Fashion-BEAUTY ");
        add("Technology");
        db.execute("""
                update categories set is_active=false where slug='fashion-beauty';
                insert into applications(campaign_id,creator_profile_id,proposed_amount_minor,currency)
                select c.id,p.id,1,'USD' from campaigns c,creator_profiles p;
                insert into collaborations(application_id,creator_profile_id,business_profile_id)
                select a.id,a.creator_profile_id,c.business_profile_id from applications a join campaigns c on c.id=a.campaign_id;
                """);
        var before = db.queryForList("select * from campaigns order by id");
        var applications = db.queryForList("select * from applications order by id");
        var collaborations = db.queryForList("select * from collaborations order by id");
        assertEquals(1, latest.migrate().migrationsExecuted);
        latest.validate();
        var after = db.queryForList("select * from campaigns order by id");
        after.forEach(row -> {
            assertEquals(0L, row.remove("version"));
            assertNotNull(row.remove("category_id"));
        });
        assertEquals(before, after);
        assertEquals(applications, db.queryForList("select * from applications order by id"));
        assertEquals(collaborations, db.queryForList("select * from collaborations order by id"));
        assertEquals(2, db.queryForObject("""
                select count(*) from campaigns c join categories k on k.id=c.category_id
                where k.slug='fashion-beauty' and not k.is_active
                """, Integer.class));
        String other = "(select id from business_profiles where business_name='B')";
        assertThrows(DataIntegrityViolationException.class, () -> db.update("update campaigns set business_profile_id=" + other));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("update collaborations set business_profile_id=" + other));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("update campaigns set version=-1"));
        assertThrows(DataIntegrityViolationException.class, () -> db.update("update campaigns set category_id=null"));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "update campaigns set category_id=? where id=?", UUID.randomUUID(), id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Unknown", "Gaming"})
    void invalidMatchRollsBackUntilExplicitFixtureCorrection(String label) {
        legacy();
        db.update("insert into categories(name,slug) values ('Other','GAMING')");
        add("Technology");
        UUID id = add(label);
        var before = db.queryForList("select * from campaigns order by id");
        var failure = assertThrows(FlywayException.class, latest::migrate);
        assertTrue(failure.getMessage().contains("no unique catalog match"));
        assertEquals(before, db.queryForList("select * from campaigns order by id"));
        assertEquals("16", latest.info().current().getVersion().getVersion());
        db.update("update campaigns set category='Travel' where id=?", id);
        assertEquals(1, latest.migrate().migrationsExecuted);
        latest.validate();
        assertEquals("travel", db.queryForObject("""
                select slug from categories k join campaigns c on c.category_id=k.id where c.id=?
                """, String.class, id));
    }
}
