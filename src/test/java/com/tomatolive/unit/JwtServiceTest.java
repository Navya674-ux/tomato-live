package com.tomatolive.unit;

import com.tomatolive.config.AppProperties;
import com.tomatolive.security.JwtService;
import com.tomatolive.user.domain.Role;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private AppProperties props(long expirySeconds) {
        return new AppProperties(
                new AppProperties.Jwt("UnitTestSecretKeyForJwtSigningMustBe32CharsPlus!", expirySeconds, "tomato-live"),
                new AppProperties.Dispatch(30, 60, 15.0, 50, 1000, 5, 20),
                new AppProperties.Tracking(60000, 15000, 60, "tomato:tracking:events"),
                new AppProperties.Pricing(new BigDecimal("35.00"), new BigDecimal("0.05")),
                new AppProperties.Payment("webhook-secret", true),
                new AppProperties.Eval(true, ""),
                new AppProperties.Cors(List.of("http://localhost:8080"))
        );
    }

    @Test
    void generatesAndValidatesTokenClaims() {
        Instant now = Instant.parse("2026-12-26T12:00:00Z");
        JwtService service = new JwtService(props(3600), Clock.fixed(now, ZoneOffset.UTC));

        JwtService.TokenResult issued = service.generateToken(42L, "alice@example.com", Role.CUSTOMER);
        JwtService.ParsedToken parsed = service.parseAndValidate(issued.token());

        assertThat(parsed.userId()).isEqualTo(42L);
        assertThat(parsed.email()).isEqualTo("alice@example.com");
        assertThat(parsed.role()).isEqualTo(Role.CUSTOMER);
        assertThat(parsed.expiresAt()).isEqualTo(now.plusSeconds(3600));
    }

    @Test
    void rejectsExpiredToken() {
        Instant issuedAt = Instant.parse("2026-12-26T12:00:00Z");
        JwtService issuer = new JwtService(props(60), Clock.fixed(issuedAt, ZoneOffset.UTC));
        JwtService validator = new JwtService(props(60), Clock.fixed(issuedAt.plusSeconds(61), ZoneOffset.UTC));

        String token = issuer.generateToken(7L, "bob@example.com", Role.RIDER).token();

        assertThatThrownBy(() -> validator.parseAndValidate(token))
                .isInstanceOf(JwtService.InvalidJwtException.class);
    }

    @Test
    void rejectsTamperedToken() {
        JwtService service = new JwtService(props(3600), Clock.systemUTC());
        String token = service.generateToken(9L, "eve@example.com", Role.CUSTOMER).token();
        String tampered = token.substring(0, token.length() - 2) + "XX";

        assertThatThrownBy(() -> service.parseAndValidate(tampered))
                .isInstanceOf(JwtService.InvalidJwtException.class);
    }
}
