import { api } from "./api.js";
import { artwork, escape, submit, yuan } from "./ui.js";

export function publishPage(context) {
    context.show(`
        <div class="title-row"><h1>发布商品</h1></div>
        <form class="panel stack listing-form">
            <h2>商品信息</h2>
            <label class="stack tight">商品名称<input name="title" maxlength="100" required></label>
            <label class="stack tight">分类
                <select name="category">
                    <option>书籍教材</option><option>数码电子</option>
                    <option>生活用品</option><option>文体用品</option>
                </select>
            </label>
            <label class="stack tight">商品描述<textarea name="description" rows="3" maxlength="2000" required></textarea></label>
            <label class="stack tight">库存数量<input type="number" name="quantity" min="1" max="2147483647" step="1" value="1" required></label>
            <p class="muted">演示表单发布全新未使用的样品。</p>
            <h2 class="rule">交易配置</h2>
            <label class="stack tight">交易类型
                <select name="type"><option value="SALE">售卖</option><option value="GIFT">赠送</option></select>
            </label>
            <div class="stack" data-sale>
                <label class="stack tight">单价（元）
                    <input type="number" name="unitPrice" min=".01" max="9999999999.99" step=".01" required>
                </label>
                <label class="stack tight">售后退货
                    <select name="afterSale"><option value="SUPPORTED">支持</option><option value="UNSUPPORTED">不支持</option></select>
                </label>
            </div>
            <label class="stack tight">是否包含确认阶段
                <select name="confirmation">
                    <option value="REQUIRED">包含确认阶段</option><option value="SKIPPED">不包含确认阶段</option>
                </select>
            </label>
            <div class="stack tight" data-skip hidden>
                <label class="choice"><input type="checkbox" name="autoAccept" disabled> 无需卖方接受</label>
                <p class="muted">买方下单后直接进入已选付款方式。赠送商品直接进入交付。</p>
            </div>
            <fieldset class="options" data-payments hidden disabled>
                <legend>支持的付款方式</legend>
                <label class="choice"><input type="checkbox" name="payment" value="ONLINE" checked> 模拟线上付款</label>
                <label class="choice"><input type="checkbox" name="payment" value="IN_PERSON"> 线下付款</label>
                <p class="muted">交付方式为见面交付。</p>
            </fieldset>
            <button class="button primary" type="submit">提交审核</button>
            <p class="error" role="alert"></p>
        </form>
    `, view => bindListing(view.querySelector("form"), context));
}

function bindListing(form, context) {
    const { type, confirmation, autoAccept, unitPrice } = form.elements;
    const saleFields = form.querySelector("[data-sale]");
    const skipFields = form.querySelector("[data-skip]");
    const paymentChoices = form.querySelector("[data-payments]");
    function synchronize() {
        const sale = type.value === "SALE";
        const skip = confirmation.value === "SKIPPED";
        saleFields.hidden = !sale;
        unitPrice.disabled = !sale;
        skipFields.hidden = autoAccept.disabled = !skip;
        if (!skip) autoAccept.checked = false;
        paymentChoices.hidden = paymentChoices.disabled = !(sale && skip);
    }
    type.addEventListener("change", synchronize);
    confirmation.addEventListener("change", synchronize);
    synchronize();
    submit(form, async fields => {
        const sale = type.value === "SALE";
        const skip = confirmation.value === "SKIPPED";
        const payments = fields.getAll("payment");
        if (sale && skip && payments.length === 0) throw new Error("请选择至少一种付款方式。");
        const change = await api.submitListing({
            title: fields.get("title"), description: fields.get("description"), category: fields.get("category"),
            quantity: Number(fields.get("quantity")), type: type.value,
            unitPrice: sale ? fields.get("unitPrice") : 0, afterSale: sale ? fields.get("afterSale") : null,
            confirmation: confirmation.value, acceptance: autoAccept.checked ? "SKIPPED" : "REQUIRED",
            payments, deliveries: skip ? ["MEETUP"] : []
        });
        if (!form.isConnected) return;
        context.announce("商品已提交，等待管理员审核。");
        location.hash = "#product/" + change.id;
    });
}

export async function reviewPage(context) {
    const products = await api.reviewQueue();
    context.show(`
        <div class="title-row"><h1>商品审核</h1><span class="muted">待审核 ${products.length} 件</span></div>
        ${products.length ? `<div class="grid">${products.map(product => `
            <article class="panel stack">
                ${artwork(product.title)}
                <h2><a href="#product/${escape(product.id)}">${escape(product.title)} →</a></h2>
                <p class="muted">${yuan(product.unitPrice)} · 库存 ${product.availableQuantity} 件</p>
                <form class="stack tight" data-id="${escape(product.id)}" data-version="${product.version}">
                    <input type="text" name="reason" maxlength="500" placeholder="驳回原因（驳回时填写）">
                    <div class="controls">
                        <button class="button primary" type="submit" value="APPROVED">审核通过</button>
                        <button class="button" type="submit" value="REJECTED">驳回草稿</button>
                    </div>
                    <p class="error" role="alert"></p>
                </form>
            </article>`).join("")}</div>`
            : '<p class="empty">暂无待审核商品。</p>'}
    `, view => {
        view.querySelectorAll("form[data-id]").forEach(form => submit(form, async (fields, button) => {
            const outcome = button?.value || "APPROVED";
            const reason = (fields.get("reason") || "").trim();
            if (outcome === "REJECTED" && !reason) {
                throw new Error("驳回商品时请填写原因。");
            }
            const decision = outcome === "APPROVED" ? { outcome } : { outcome, reason };
            await api.reviewListing(form.dataset.id, {
                version: Number(form.dataset.version), decision
            });
            context.announce(outcome === "APPROVED" ? "审核通过，商品已发布。" : "已驳回为草稿。");
            context.refresh();
        }));
    });
}
