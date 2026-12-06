package it.govpay.pendenze;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import it.govpay.common.utils.DateTimePatterns;

@SpringBootTest
@ActiveProfiles("test")
class ClockApplicazioneTest {

    @Autowired
    private Clock clock;

    @Test
    void ilClockDelContestoUsaIlFusoDiDefault() {
        assertThat(clock.getZone()).isEqualTo(ZoneId.of(DateTimePatterns.DEFAULT_TIME_ZONE));
    }
}
