package cn.campusmarket.user.domain;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** A verified account, with ordinary trading roles and any platform roles assigned to it. */
public record UserAccount(long id, String email, Set<UserRole> roles) {
    public UserAccount {
        Objects.requireNonNull(email, "Account email is required");
        var effectiveRoles = EnumSet.of(UserRole.BUYER, UserRole.SELLER);
        effectiveRoles.addAll(roles);
        roles = Set.copyOf(effectiveRoles);
    }

    public boolean hasRole(UserRole role) {
        return roles.contains(role);
    }
}
