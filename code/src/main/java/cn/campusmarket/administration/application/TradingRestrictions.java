package cn.campusmarket.administration.application;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Guards new trades. Callers hold the product lock before locking any account rows. */
@Component
public class TradingRestrictions {
    private final ModerationStore store;
    private final Clock clock;

    public TradingRestrictions(ModerationStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public void requireAccountUnrestricted(long accountId) {
        if (!store.lockAccount(accountId)) {
            throw new SecurityException("The trading account does not exist");
        }
        if (store.activeRestriction(accountId, clock.instant()).isPresent()) {
            throw new SecurityException("The account is currently restricted from new trades");
        }
    }

    public void requireReservationAllowed(UUID productId, long buyer, long seller) {
        if (store.reservationsRestricted(productId)) {
            throw new IllegalStateException("New reservations are restricted for this product");
        }
        requireAccountUnrestricted(Math.min(buyer, seller));
        requireAccountUnrestricted(Math.max(buyer, seller));
    }
}
