package cn.campusmarket.product.application;

import cn.campusmarket.product.domain.Product;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.AccessPolicy;
import cn.campusmarket.user.domain.UserAccount;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases enforce visibility before returning details, lists or review history. */
@Service
@Transactional(readOnly = true)
public class ProductCatalog {
    private final ProductStore products;
    private final UserAccountStore accounts;
    private final AccessPolicy access;

    public ProductCatalog(ProductStore products, UserAccountStore accounts, AccessPolicy access) {
        this.products = products;
        this.accounts = accounts;
        this.access = access;
    }

    public List<ProductStore.Listing> search(OptionalLong viewerId, ProductQuery query) {
        if (query.status() == Product.Status.PUBLISHED) {
            return products.search(query, OptionalLong.empty());
        }
        Optional<UserAccount> viewer = loadViewer(viewerId);
        if (access.canAdminister(viewer)) {
            return products.search(query, OptionalLong.empty());
        }
        return viewer.map(user -> products.search(query, OptionalLong.of(user.id())))
                .orElseGet(List::of);
    }

    public Optional<Product> find(OptionalLong viewerId, UUID productId) {
        Optional<UserAccount> viewer = loadViewer(viewerId);
        return products.find(productId)
                .filter(
                        product ->
                                product.status() == Product.Status.PUBLISHED
                                        || canReadPrivate(viewer, product));
    }

    public List<ProductStore.ReviewEntry> reviewHistory(long viewerId, UUID productId) {
        Optional<UserAccount> viewer = accounts.findById(viewerId);
        if (products.find(productId).filter(product -> canReadPrivate(viewer, product)).isEmpty()) {
            throw new SecurityException(
                    "Only the seller and administrators can read review history");
        }
        return products.reviewHistory(productId);
    }

    private Optional<UserAccount> loadViewer(OptionalLong viewerId) {
        return viewerId.isEmpty() ? Optional.empty() : accounts.findById(viewerId.getAsLong());
    }

    private boolean canReadPrivate(Optional<UserAccount> viewer, Product product) {
        return access.canAdminister(viewer) || access.canManageProduct(viewer, product.sellerId());
    }
}
