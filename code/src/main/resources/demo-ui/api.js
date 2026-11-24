const base = "/api/demo";

async function request(path, payload) {
    const options = payload === undefined ? {} : {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload)
    };
    const response = await fetch(base + path, { ...options, cache: "no-store" });
    if (!response.ok) {
        const error = await response.json().catch(() => ({}));
        throw new Error(error.detail ?? "暂时无法完成操作，请重试。");
    }
    return response.json();
}

export const api = {
    viewer: () => request("/viewer"),
    switchViewer: persona => request("/viewer", { persona }),
    products: filters => request("/products?" + new URLSearchParams(filters)),
    product: id => request("/products/" + encodeURIComponent(id)),
    submitListing: form => request("/listings", form),
    reviewQueue: () => request("/listings/review-queue"),
    reviewListing: (id, form) => request("/listings/" + encodeURIComponent(id) + "/review", form),
    orders: offset => request("/orders?offset=" + offset),
    order: id => request("/orders/" + encodeURIComponent(id)),
    reserve: form => request("/orders", form),
    advance: (id, action, form) => request("/orders/" + encodeURIComponent(id) + "/" + action, form)
};
