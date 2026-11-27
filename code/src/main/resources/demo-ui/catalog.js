import { api } from "./api.js";
import { artwork, escape, optionText, pager, submit, yuan } from "./ui.js";

const categories = ["", "书籍教材", "数码电子", "生活用品", "文体用品"];
const filters = { category: "", keyword: "", minPrice: "", maxPrice: "", tradeType: "", offset: 0 };

export async function marketPage(context) {
    const items = await api.products(Object.fromEntries(
        Object.entries(filters).filter(([, value]) => value !== "")
    ));
    context.show(`
        <form id="catalog-filters">
            <div class="title-row">
                <h1>商品广场</h1>
                <div class="search" role="search">
                    <input type="search" name="keyword" aria-label="关键词" maxlength="100"
                        placeholder="搜索商品名称或描述" value="${escape(filters.keyword)}">
                    <button class="button primary" type="submit">搜索</button>
                </div>
            </div>
            <div class="filters">
                <div class="filter-row">
                    <span class="filter-title">分类</span>
                    <div class="categories">${categories.map(category => `
                        <button type="submit" class="category" data-category="${category}"
                            aria-pressed="${filters.category === category}">${category || "全部"}</button>
                    `).join("")}</div>
                </div>
                <div class="filter-row">
                    <span class="filter-title">价格</span>
                    <div class="controls">
                        <input type="number" name="minPrice" aria-label="最低价" placeholder="最低价"
                            min="0" max="9999999999.99" step=".01" value="${escape(filters.minPrice)}">
                        <span aria-hidden="true">—</span>
                        <input type="number" name="maxPrice" aria-label="最高价" placeholder="最高价"
                            min="0" max="9999999999.99" step=".01" value="${escape(filters.maxPrice)}">
                    </div>
                    <label class="controls">
                        <span class="muted">交易类型</span>
                        <select name="tradeType">
                            ${[["", "全部"], ["SALE", "售卖"], ["GIFT", "赠送"]].map(([key, name]) =>
                                `<option value="${key}" ${key === filters.tradeType ? "selected" : ""}>${name}</option>`).join("")}
                        </select>
                    </label>
                    <span class="muted">状态　已发布</span>
                    <button class="link-button reset" type="button" data-reset>重置</button>
                </div>
            </div>
        </form>
        <section class="results" aria-labelledby="products-heading">
            <div class="result-label"><h2 id="products-heading">${filters.category || "全部商品"}</h2>
                <span class="muted">本页 ${items.length} 件</span>
            </div>
            ${items.length ? `<div class="grid">${items.map(card).join("")}</div>`
                : '<p class="empty">没有符合条件的商品。</p>'}
            ${pager(filters.offset, items.length)}
        </section>
    `, view => {
        const form = view.querySelector("#catalog-filters");
        form.addEventListener("submit", event => {
            event.preventDefault();
            const fields = Object.fromEntries(new FormData(form));
            if (fields.minPrice && fields.maxPrice && Number(fields.minPrice) > Number(fields.maxPrice)) {
                context.announce("最低价不能超过最高价。");
                return;
            }
            Object.assign(filters, fields, {
                offset: 0,
                category: event.submitter?.dataset.category ?? filters.category
            });
            context.refresh();
        });
        view.querySelector("[data-reset]").onclick = () => {
            Object.assign(filters, { category: "", keyword: "", minPrice: "", maxPrice: "", tradeType: "", offset: 0 });
            context.refresh();
        };
        view.querySelectorAll("[data-offset]").forEach(button => {
            button.onclick = () => {
                filters.offset = Number(button.dataset.offset);
                context.refresh();
            };
        });
    });
}

function card(item) {
    return `<a class="card" href="#product/${escape(item.id)}">
        ${artwork(item.title)}
        <h3>${escape(item.title)}</h3>
        <div class="price">${yuan(item.unitPrice)}</div>
        <div class="between card-meta"><span>林同学 · ${escape(item.category)}</span>
            <span>库存 ${item.availableQuantity} 件</span></div>
    </a>`;
}

export async function productPage(context, id) {
    const product = await api.product(id);
    const { details } = product;
    const terms = details.terms;
    const own = product.sellerId === context.viewer.accountId;
    const isAdmin = context.viewer.persona === "ADMIN";
    const autoAccept = terms.acceptance === "SKIPPED";
    const available = product.status === "PUBLISHED" && details.availableQuantity > 0;
    const sellerLabel = product.sellerLabel || "林同学";
    context.show(`
        <a class="back muted" href="#market">商品广场 / 商品详情</a>
        <div class="panel detail-layout">
            <div class="stack">
                ${artwork(details.title, true)}
                <h2>发布者 ${escape(sellerLabel)}</h2>
            </div>
            <div class="stack">
                <h1>${escape(details.title)}</h1>
                <p class="muted">${escape(details.category)} · ${details.condition === "SECOND_HAND" ? "二手" : "全新"}
                    · 库存 ${details.availableQuantity} 件</p>
                <p class="price money">${yuan(terms.unitPrice)} / 件</p>
                ${terms.type === "SALE" ? `<p class="muted">${terms.afterSale === "SUPPORTED"
                    ? "支持售后退款 · 收货后168小时内可申请" : "不支持售后退货"}</p>` : ""}
                <div class="rule stack tight">
                    <h2>${terms.confirmation === "REQUIRED" ? "包含确认阶段" : "不包含确认阶段"}</h2>
                    <p class="muted">${terms.confirmation === "REQUIRED" ? "卖方接受后，双方协商并确认交易方案。"
                        : "从卖方支持的途径中选择本次交易方案。"}</p>
                    ${autoAccept ? '<span class="tag">无需卖方接受</span>' : ""}
                </div>
                ${own || isAdmin || !available ? `<p class="note">${product.status === "PENDING_REVIEW"
                    ? "商品正在等待管理员审核。" : own ? "这是你发布的商品。"
                    : isAdmin ? "管理员身份用于审核商品，请切换为买方体验预约下单。" : "该商品当前无法预约。"}</p>`
                    : reservationForm(product)}
            </div>
        </div>
        <section class="panel section-gap stack tight">
            <h2>商品描述与磨损情况</h2>
            <p>${escape(details.description)}</p>
            ${details.wearNotes ? `<p class="muted">${escape(details.wearNotes)}</p>` : ""}
        </section>
    `, view => {
        const form = view.querySelector("#reservation");
        if (form) bindReservation(form, context, product);
    });
}

function reservationForm(product) {
    const options = product.options;
    const autoAccept = product.details.terms.acceptance === "SKIPPED";
    return `<form class="stack" id="reservation">
        ${options.length ? `<fieldset class="options"><legend>付款与交付方式</legend>
            ${options.map((option, index) => `<label class="choice">
                <input type="radio" name="option" value="${index}" ${index === 0 ? "checked" : ""}>
                ${optionText(option)}</label>`).join("")}
        </fieldset>` : ""}
        <div class="between rule">
            <label for="quantity">${autoAccept ? "购买数量" : "预约数量"}</label>
            <div class="controls quantity">
                <button type="button" class="button" data-delta="-1" aria-label="减少预约数量">−</button>
                <input type="number" id="quantity" name="quantity" min="1" step="1"
                    max="${product.details.availableQuantity}" required value="1">
                <button type="button" class="button" data-delta="1" aria-label="增加预约数量">+</button>
            </div>
        </div>
        <div class="between"><span>${autoAccept ? "订单金额" : "预约金额"}</span><output class="price total" for="quantity">${yuan(product.details.terms.unitPrice)}</output></div>
        <button class="button primary full" type="submit">${autoAccept ? "立即下单" : "提交预约"}</button>
        <p class="muted">${autoAccept ? directOrderHint(product.details.terms.type) : "预约成功后等待卖方接受。"}</p>
        <p class="error" role="alert"></p>
    </form>`;
}

function directOrderHint(type) {
    return type === "GIFT" ? "下单后直接进入交付。" : "下单后直接进入所选付款方式。";
}

function bindReservation(form, context, product) {
    const quantity = form.elements.quantity;
    const output = form.querySelector("output");
    const unitPrice = product.details.terms.unitPrice;
    const update = () => { output.value = yuan(unitPrice * (quantity.valueAsNumber || 0)); };
    quantity.addEventListener("input", update);
    form.querySelectorAll("[data-delta]").forEach(button => {
        button.onclick = () => {
            const amount = quantity.valueAsNumber || 1;
            quantity.value = Math.max(1, Math.min(Number(quantity.max), amount + Number(button.dataset.delta)));
            update();
        };
    });
    let requestId;
    let lastSelection;
    submit(form, async fields => {
        const key = `${fields.get("quantity")}/${fields.get("option")}`;
        if (key !== lastSelection) {
            requestId = crypto.randomUUID();
            lastSelection = key;
        }
        const result = await api.reserve({
            requestId, productId: product.id, version: product.version, unitPrice,
            quantity: quantity.valueAsNumber,
            option: product.options[Number(fields.get("option"))] ?? null
        });
        if (!form.isConnected) return;
        context.announce(product.details.terms.acceptance === "SKIPPED"
            ? "下单成功。" : "预约成功，等待卖方接受。");
        location.hash = "#order/" + result.order.id;
    });
}
