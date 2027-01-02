package com.creatorcommerce.platform.campaign.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.Row;
import com.creatorcommerce.platform.campaign.repository.OfferVersionRepository.Version;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import java.math.BigInteger;
import static com.creatorcommerce.platform.campaign.service.NegotiationPolicy.*;

class NegotiationPolicyTest {
    @Test void preciseExpiryAndTurns() {
        var now=OffsetDateTime.parse("2028-02-25T18:30:00.123456Z");
        var end=expires(now);
        assertEquals(OffsetDateTime.parse("2028-03-03T18:30:00.123456Z"),end);
        var author=UUID.randomUUID();
        var other=UUID.randomUUID();
        var v=new Version(UUID.randomUUID(),1,null,author,1,"INR",0,null,now,end,true,1,now,true);
        turn(v,other,end.minusNanos(1000),true);
        assertThrows(ResourceConflictException.class,()->turn(v,other,end,true));
        assertThrows(ResourceConflictException.class,()->turn(v,author,now,false));
        assertThrows(ResourceConflictException.class,()->turn(v,author,now,true));
        turn(v,author,end,false);
        turn(v,other,end,false);
        assertThrows(ResourceConflictException.class,()->next(Integer.MAX_VALUE));
    }

    @Test void exactArithmetic() {
        var row=new Row(null,null,null,null,null,null,null,null,100,2,true,false);
        limits(row,1,BigInteger.valueOf(99),1);
        assertThrows(ResourceConflictException.class,()->limits(row,2,BigInteger.ZERO,1));
        assertThrows(ResourceConflictException.class,()->limits(row,1,BigInteger.valueOf(99),2));
        assertThrows(ResourceConflictException.class,()->limits(row,1,BigInteger.TEN.pow(30),1));
    }

    @Test void assentBoundaries() {
        var now=OffsetDateTime.parse("2028-02-25T18:30:00.123456Z");
        var version=new Version(UUID.randomUUID(),1,null,UUID.randomUUID(),1,"INR",0,null,
                now,expires(now),true,1,now,true);
        assertTrue(timely(version,now));
        assertFalse(timely(version,now.minusNanos(1000)));
    }
}
