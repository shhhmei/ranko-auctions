package com.ranko.identity;

import com.ranko.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the ORM round trip end to end, and that the constraints declared in SQL are
 * actually enforced — not merely declared. Every constraint this project relies on for
 * correctness (idempotency keys, one-bid-per-whatever) gets a test like this.
 */
@IntegrationTest
class UserAccountPersistenceTest {

    @Autowired
    private UserAccountRepository users;

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    @DisplayName("saves and reloads a user with all fields intact")
    void roundTrip() {
        var saved = users.save(new UserAccount("mara@example.com", "Mara Quinn", UserRole.ARTIST));

        var loaded = users.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getEmail()).isEqualTo("mara@example.com");
        assertThat(loaded.getDisplayName()).isEqualTo("Mara Quinn");
        assertThat(loaded.getRole()).isEqualTo(UserRole.ARTIST);
        assertThat(loaded.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("email uniqueness is case-insensitive")
    void emailIsUniqueIgnoringCase() {
        users.save(new UserAccount("dupe@example.com", "First", UserRole.BIDDER));

        assertThatThrownBy(() ->
                users.saveAndFlush(new UserAccount("DUPE@Example.com", "Second", UserRole.BIDDER)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("lookup by email ignores case")
    void findsByEmailIgnoringCase() {
        var saved = users.save(new UserAccount("Casey@Example.com", "Casey", UserRole.BIDDER));

        assertThat(users.findByEmailIgnoringCase("casey@example.com"))
                .contains(saved);
    }
}
