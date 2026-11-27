package cn.campusmarket.order.domain;

import cn.campusmarket.product.domain.TradeTerms;
import java.time.Instant;
import java.util.Objects;

public record TradeProposal(
        long version,
        TradeTerms.Option option,
        Instant buyerConfirmedAt,
        Instant sellerConfirmedAt) {
    public TradeProposal {
        Objects.requireNonNull(option);
    }

    public static TradeProposal next(TradeProposal previous, TradeTerms.Option option) {
        return new TradeProposal(previous == null ? 1 : previous.version + 1, option, null, null);
    }

    public TradeProposal confirm(long expectedVersion, boolean buyer, Instant now) {
        if (version != expectedVersion) {
            throw new IllegalStateException("The proposal was revised");
        }
        return buyer
                ? new TradeProposal(
                        version,
                        option,
                        buyerConfirmedAt == null ? now : buyerConfirmedAt,
                        sellerConfirmedAt)
                : new TradeProposal(
                        version,
                        option,
                        buyerConfirmedAt,
                        sellerConfirmedAt == null ? now : sellerConfirmedAt);
    }

    public boolean agreed() {
        return buyerConfirmedAt != null && sellerConfirmedAt != null;
    }
}
