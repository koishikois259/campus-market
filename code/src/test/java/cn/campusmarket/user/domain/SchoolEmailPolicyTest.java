package cn.campusmarket.user.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SchoolEmailPolicyTest {
    private final SchoolEmailPolicy policy =
            new SchoolEmailPolicy(Set.of("students.example.edu", " STAFF.EXAMPLE.EDU "));

    @Test
    void normalizesCampusAddresses() {
        assertEquals(
                "jane.doe+books@staff.example.edu",
                policy.normalizeAndValidate(" Jane.Doe+Books@STAFF.EXAMPLE.EDU "));
        assertEquals(
                "reader@students.example.edu",
                policy.normalizeAndValidate("reader@students.example.edu"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "reader@outside.edu",
                "reader@staff.example.edu.attacker.test",
                "reader@other.staff.example.edu"
            })
    void requiresExactConfiguredDomain(String email) {
        assertThrows(IllegalArgumentException.class, () -> policy.normalizeAndValidate(email));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "missing-at.staff.example.edu",
                "first..last@staff.example.edu",
                "reader@ staff.example.edu",
                "reader@@staff.example.edu"
            })
    void rejectsMalformedAddresses(String email) {
        assertThrows(IllegalArgumentException.class, () -> policy.normalizeAndValidate(email));
    }

    @Test
    void rejectsLocalPartsLongerThan64Characters() {
        String email = "a".repeat(65) + "@staff.example.edu";
        assertThrows(IllegalArgumentException.class, () -> policy.normalizeAndValidate(email));
    }

    @Test
    void requiresAtLeastOneConfiguredDomain() {
        assertThrows(IllegalArgumentException.class, () -> new SchoolEmailPolicy(Set.of()));
    }
}
