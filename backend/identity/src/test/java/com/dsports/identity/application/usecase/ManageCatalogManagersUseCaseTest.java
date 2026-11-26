package com.dsports.identity.application.usecase;

import com.dsports.identity.application.usecase.ManageGroundOwnersUseCaseTest.Fake;
import com.dsports.identity.domain.exception.ErrorCode;
import com.dsports.identity.domain.exception.IdentityDomainException;
import com.dsports.shared.application.TransactionRunner;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The catalog-manager role shares the grant, revoke and audit rules of the ground-owner role; only the role name and the wording differ. */
class ManageCatalogManagersUseCaseTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-0000000000ad");

    private final Fake roles = new Fake();
    private final TransactionRunner immediate = new TransactionRunner() {
        @Override
        public <T> Mono<T> inTransaction(Supplier<Mono<T>> work) {
            return Mono.defer(work);
        }
    };
    private final ManageCatalogManagersUseCase useCase = new ManageCatalogManagersUseCase(roles, immediate, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void grantingTheRoleIsAuditedWithTheCatalogManagerRoleName() {
        var asha = roles.register("asha@example.com");

        assertThat(useCase.grant(ADMIN, "asha@example.com").block().changed()).isTrue();

        assertThat(roles.audit).singleElement().satisfies(e -> {
            assertThat(e.role()).isEqualTo("CATALOG_MANAGER");
            assertThat(e.action()).isEqualTo("GRANTED");
            assertThat(e.actorId()).isEqualTo(ADMIN);
            assertThat(e.targetId()).isEqualTo(asha.id());
        });
    }

    @Test
    void aCatalogManagerCannotBeMadeBySelfGrant() {
        var admin = roles.register("admin@example.com");

        assertThatThrownBy(() -> useCase.grant(admin.id(), "admin@example.com").block())
            .isInstanceOfSatisfying(IdentityDomainException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CANNOT_CHANGE_OWN_ROLE));
        assertThat(roles.audit).isEmpty();
    }

    @Test
    void removingTheRoleFromSomeoneWhoDoesNotHoldItSaysSoInTheRightWords() {
        var asha = roles.register("asha@example.com");

        assertThatThrownBy(() -> useCase.revoke(ADMIN, asha.id()).block()).hasMessageContaining("not a catalog manager");
        assertThat(roles.audit).isEmpty();
    }

    @Test
    void theRoleIsNotAnAdministratorRole() {
        assertThat(ManageCatalogManagersUseCase.ROLE).isEqualTo("CATALOG_MANAGER").isNotEqualTo("ADMIN");
    }
}
