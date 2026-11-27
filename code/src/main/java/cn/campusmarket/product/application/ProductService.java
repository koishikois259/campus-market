package cn.campusmarket.product.application;

import cn.campusmarket.administration.application.TradingRestrictions;
import cn.campusmarket.audit.application.Audited;
import cn.campusmarket.audit.domain.OperationLog.Action;
import cn.campusmarket.audit.domain.OperationLog.Subject;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Write use cases for the product lifecycle. Actor IDs come from trusted application context. */
@Service
public class ProductService {
    private final ProductStore products;
    private final UserAccountStore accounts;
    private final AccessPolicy access;

    private final TradingRestrictions restrictions;

    public ProductService(
            ProductStore products,
            UserAccountStore accounts,
            AccessPolicy access,
            TradingRestrictions restrictions) {
        this.products = products;
        this.accounts = accounts;
        this.access = access;
        this.restrictions = restrictions;
    }

    @Transactional
    public Product createDraft(long actorId, ProductDetails details) {
        requireSeller(actorId, actorId);
        Product draft = Product.draft(UUID.randomUUID(), actorId, details);
        products.insert(draft);
        return draft;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Product createReturnedDraft(long seller, ProductDetails details) {
        requireSeller(seller, seller);
        var draft = Product.returnedDraft(UUID.randomUUID(), seller, details);
        products.insert(draft);
        return draft;
    }

    /** Validates a complete listing and places it in the administrator's review queue. */
    @Transactional
    @Audited(value = Action.PRODUCT_SUBMITTED_FOR_REVIEW, subject = Subject.PRODUCT)
    public Product submitNewListing(long actorId, ProductDetails details) {
        requireSeller(actorId, actorId);
        restrictions.requireAccountUnrestricted(actorId);
        var product = Product.draft(UUID.randomUUID(), actorId, details);
        product.submitForReview(product.version());
        products.insert(product);
        return product;
    }

    @Transactional
    @Audited(value = Action.PRODUCT_REVISED, subject = Subject.PRODUCT)
    public Product revise(long actorId, UUID productId, long version, ProductDetails details) {
        return updateOwned(actorId, productId, product -> product.revise(version, details));
    }

    @Transactional
    @Audited(value = Action.PRODUCT_SUBMITTED_FOR_REVIEW, subject = Subject.PRODUCT)
    public Product submitForReview(long actorId, UUID productId, long version) {
        return updateOwned(
                actorId,
                productId,
                product -> {
                    restrictions.requireAccountUnrestricted(actorId);
                    product.submitForReview(version);
                });
    }

    @Transactional
    @Audited(value = Action.PRODUCT_WITHDRAWN, subject = Subject.PRODUCT)
    public Product withdraw(long actorId, UUID productId, long version) {
        return updateOwned(actorId, productId, product -> product.withdraw(version));
    }

    @Transactional
    @Audited(value = Action.PRODUCT_REVIEWED, subject = Subject.PRODUCT)
    public Product review(long actorId, UUID productId, long version, ReviewDecision decision) {
        if (!access.canAdminister(accounts.findById(actorId))) {
            throw new SecurityException("Only administrators can review products");
        }
        Product product = loadForUpdate(productId);
        if (decision.outcome() == ReviewDecision.Outcome.APPROVED) {
            restrictions.requireAccountUnrestricted(product.sellerId());
        }
        product.applyReview(version, decision);
        products.update(product, version);
        products.appendReview(productId, version, actorId, decision);
        return product;
    }

    private Product updateOwned(long actorId, UUID productId, Consumer<Product> change) {
        Product product = loadForUpdate(productId);
        requireSeller(actorId, product.sellerId());
        long version = product.version();
        change.accept(product);
        products.update(product, version);
        return product;
    }

    private Product loadForUpdate(UUID productId) {
        return products.findForUpdate(productId)
                .orElseThrow(() -> new NoSuchElementException("Product does not exist"));
    }

    private void requireSeller(long actorId, long sellerId) {
        if (!access.canManageProduct(accounts.findById(actorId), sellerId)) {
            throw new SecurityException("Only the seller may manage this product");
        }
    }
}
