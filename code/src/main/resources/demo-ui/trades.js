import { api } from "./api.js";
import { artwork, date, escape, optionText, pager, statuses, submit, yuan } from "./ui.js";

const events = {
    ORDER_RESERVED: "买方提交预约", ORDER_ACCEPTED: "卖方接受预约", ORDER_REJECTED: "卖方拒绝预约",
    ORDER_EXPIRED: "订单到期", PLAN_PROPOSED: "提交交易方案", PLAN_CONFIRMED: "确认交易方案",
    CANCELLATION_REQUESTED: "申请取消", CANCELLATION_ANSWERED: "答复取消申请",
    PAYMENT_STARTED: "发起模拟付款", PAYMENT_SIMULATED: "模拟付款结果",
    PAYMENT_OFFLINE_CONFIRMED: "卖方确认线下收款", FUNDS_PROCESSED: "模拟资金处理",
    MEETUP_HANDOVER_RECORDED: "卖方登记交件", RECEIPT_CONFIRMED: "买方确认收货"
};
const eventResults = { SUCCEEDED: "成功", REJECTED: "拒绝", FAILED: "失败", NO_CHANGE: "无状态变化" };
const cancellationStates = { PENDING: "待对方答复", APPROVED: "已同意", REJECTED: "已拒绝", CLOSED: "已关闭" };
const preliminary = new Set(["AWAITING_SELLER", "NEGOTIATING", "AWAITING_PAYMENT", "AWAITING_DELIVERY"]);
let offset = 0;

export async function tradesPage(context) {
    const rows = await api.orders(offset);
    context.show(`
        <div class="title-row"><h1>我的交易</h1><span class="muted">${context.viewer.label}的预约与订单</span></div>
        ${rows.length ? `<div class="table-wrap"><table>
            <thead><tr><th>预约商品</th><th>身份</th><th>数量</th><th>订单金额</th><th>状态</th><th>预约时间</th></tr></thead>
            <tbody>${rows.map(row => `<tr>
                <td><a href="#order/${escape(row.id)}">${escape(row.title)} →</a></td>
                <td>${row.buyer ? "买方" : "卖方"}</td><td class="cell-count">${row.quantity} 件</td>
                <td>${yuan(row.total)}</td><td><span class="tag">${statuses[row.status]}</span></td>
                <td class="muted">${date(row.reservedAt)}</td>
            </tr>`).join("")}</tbody>
        </table></div>` : '<div class="panel empty">暂无预约或订单。<br><a href="#market">前往商品广场 →</a></div>'}
        ${pager(offset, rows.length)}
    `, view => {
        view.querySelectorAll("[data-offset]").forEach(button => {
            button.onclick = () => {
                offset = Number(button.dataset.offset);
                context.refresh();
            };
        });
    });
}

export async function orderPage(context, id) {
    const detail = await api.order(id);
    showOrder(context, detail);
}

function showOrder(context, detail) {
    const { order, snapshot } = detail;
    const autoAccept = snapshot.terms.acceptance === "SKIPPED";
    context.show(`
        <a class="back" href="#orders">← 返回我的交易</a>
        <div class="title-row">
            <div class="controls"><h1>订单详情</h1><span class="tag">${statuses[order.status]}</span></div>
            <span class="muted order-ref">订单 ${escape(order.id.slice(0, 8))} ·
                ${autoAccept ? "无需卖方接受" : snapshot.terms.confirmation === "REQUIRED"
                    ? "包含确认阶段" : "不包含确认阶段"}</span>
        </div>
        ${timeline(order.status, autoAccept)}
        <div class="order-layout">
            <div class="stack">
                <section class="panel stack">
                    <h2>下单快照</h2>
                    <div class="snapshot">
                        ${artwork(snapshot.title)}
                        <div class="stack tight"><h3>${escape(snapshot.title)}</h3>
                            <p class="muted">${yuan(snapshot.terms.unitPrice)} × ${snapshot.quantity} 件</p>
                            ${snapshot.terms.type === "GIFT" ? '<p class="muted">免费赠送</p>' : ""}
                        </div>
                    </div>
                    <p class="price total">合计 ${yuan(order.total)}</p>
                </section>
                <section class="panel stack">
                    <h2>交易双方</h2>
                    <div class="between"><span>买方 ${escape(order.buyerLabel || "周同学")}${order.buyer ? "（我）" : ""}</span>
                        <span>卖方 ${escape(order.sellerLabel || "林同学")}${order.buyer ? "" : "（我）"}</span></div>
                </section>
                ${history(detail.events, autoAccept)}
            </div>
            <aside class="stack">
                ${nextActions(detail)}
                ${cancellation(detail, context.viewer.accountId)}
            </aside>
        </div>
    `, view => bindActions(view, context, order.id));
}

function timeline(status, autoAccept) {
    if (status === "CANCELLED") return "";
    const current = ["AWAITING_SELLER", "NEGOTIATING"].includes(status) ? 0
        : status === "COMPLETED" ? 2 : 1;
    return `<ol class="panel timeline" aria-label="交易进度">${[autoAccept ? "下单" : "预约与卖方接受", "付款与交付", "收货与结算"]
        .map((label, index) => `<li ${index === current ? 'aria-current="step"' : ""}>${index + 1} ${label}</li>`).join("")}</ol>`;
}

function history(entries, autoAccept) {
    return `<section class="panel stack">
        <h2>处理记录</h2>
        ${entries.length ? `<ul class="log-list">${entries.map(entry => `<li>
            <time datetime="${escape(entry.at)}">${date(entry.at)}</time>
            ${escape(autoAccept && entry.action === "ORDER_RESERVED" ? "买方直接下单"
                : events[entry.action] ?? entry.action)} · <small>${eventResults[entry.result]}</small>
        </li>`).join("")}</ul>` : '<p class="muted">暂无处理记录。</p>'}
    </section>`;
}

function nextActions(detail) {
    const { order, progress, payment, snapshot } = detail;
    switch (order.status) {
        case "AWAITING_SELLER":
            return panel("等待卖方接受", `
                ${detail.acceptanceDeadline ? `<p class="note">接受截止时间 ${date(detail.acceptanceDeadline)}</p>` : ""}
                ${order.buyer ? '<p class="muted">卖方接受后可继续交易。</p>'
                    : stepForm([["ACCEPT", "接受预约"], ["REJECT", "拒绝预约"]])}`);
        case "NEGOTIATING":
            return negotiation(detail);
        case "AWAITING_PAYMENT":
            return panel("模拟线上付款", `
                <p class="price money">${yuan(order.total)}</p>
                <p class="note">付款截止时间 ${date(detail.paymentDeadline)}</p>
                ${payment?.capture === "FAILED" ? '<p class="error">上次模拟付款失败，可重新尝试。</p>' : ""}
                ${order.buyer ? `<form class="stack" data-action="payment">
                    <button class="button primary full" type="submit" value="success">模拟付款成功</button>
                    <button class="button full" type="submit" value="failure">模拟付款失败</button>
                    <p class="error" role="alert"></p>
                </form>` : '<p class="muted">等待买方完成模拟付款。</p>'}`);
        case "AWAITING_DELIVERY":
            return handover(detail);
        case "COMPLETED":
            return panel("交易已完成", `
                <p class="note">${snapshot.terms.type === "GIFT" ? "赠送已收货" : "已收货 · 付款已确认"}</p>
                ${payment?.capture === "SUCCEEDED" ? `
                    <p>模拟结算 · ${payment.settlement === "SUCCEEDED" ? "已结算"
                        : payment.settlement === "FAILED" ? "结算失败" : "等待系统结算"}</p>
                    <button class="button" type="button" data-refresh>刷新订单</button>` : ""}`);
        default:
            return panel("订单已取消", `<p class="muted">关闭时间 ${date(progress.closedAt)}</p>`);
    }
}

function negotiation(detail) {
    const { order, progress, snapshot } = detail;
    const proposal = progress.proposal;
    const confirmed = order.buyer ? proposal?.buyerConfirmedAt : proposal?.sellerConfirmedAt;
    return panel("确认交易方案", `
        <p class="note">${proposal ? `当前方案 ${optionText(proposal.option)}<br>
            买方 ${proposal.buyerConfirmedAt ? "已确认" : "待确认"} · 卖方 ${proposal.sellerConfirmedAt ? "已确认" : "待确认"}`
            : "双方确认同一方案后进入付款或交付。修改方案会清除原确认记录。"}</p>
        ${proposal && !confirmed ? stepForm([["CONFIRM", "确认当前方案"]], proposal.version) : ""}
        <form class="stack rule" data-action="proposal">
            ${snapshot.terms.type === "SALE" ? `<label class="stack tight">付款方式
                <select name="payment"><option value="ONLINE">线上付款</option><option value="IN_PERSON">线下付款</option></select>
            </label>` : ""}
            <p class="muted">交付方式　见面交付</p>
            <button class="button full" type="submit">${proposal ? "保存新方案" : "提交交易方案"}</button>
            <p class="error" role="alert"></p>
        </form>`);
}

function handover(detail) {
    const { order, progress } = detail;
    const actions = [];
    const meetup = detail.deliveryMethod === "MEETUP";
    if (!order.buyer && detail.paymentMethod === "IN_PERSON" && !progress.paidAt) {
        actions.push(["OFFLINE_PAID", "确认线下收款"]);
    }
    if (!order.buyer && meetup && !progress.handedOverAt) actions.push(["HAND_OVER", "登记见面交件"]);
    if (order.buyer && !progress.receivedAt && progress.handedOverAt) actions.push(["RECEIVE", "确认收货"]);
    const offline = detail.paymentMethod === "IN_PERSON";
    const gift = detail.snapshot.terms.type === "GIFT";
    const heading = offline ? "线下付款" : gift ? "赠送交付" : "付款与交付";
    return panel(heading, `
        <p class="note">${optionText({ payment: detail.paymentMethod, delivery: detail.deliveryMethod })}</p>
        ${offline ? `<p class="price money">${yuan(order.total)}</p>
            <p class="muted">${progress.paidAt ? "卖方已确认收款。" : "请按约定线下付款，收款由卖方确认。"}</p>` : ""}
        <p>交件 · ${progress.handedOverAt ? "已登记" : "待交件"}</p>
        <p>收货 · ${progress.receivedAt ? "已确认" : "待买方确认"}</p>
        ${actions.length ? stepForm(actions) : '<p class="muted">等待对方操作。</p>'}`);
}

function cancellation(detail, actorId) {
    const { order, progress, cancellation: entry } = detail;
    const open = preliminary.has(order.status) && !progress.paidAt && !progress.receivedAt
        && !progress.handedOverAt && !progress.pickedUpAt;
    if (entry?.decision === "PENDING") {
        return panel("取消申请", `<p class="note">${escape(entry.reason)}</p>
            ${open && entry.requester !== actorId ? `<form class="controls" data-action="cancellation/answer">
                <input type="hidden" name="requestId" value="${entry.id}">
                <button class="button primary" type="submit" value="agree">同意取消</button>
                <button class="button" type="submit" value="decline">拒绝取消</button>
                <p class="error" role="alert"></p>
            </form>` : '<p class="muted">等待对方答复。</p>'}`);
    }
    const previous = entry ? `<p class="muted">上次申请 ${cancellationStates[entry.decision]}</p>` : "";
    if (!open) return entry ? panel("取消记录", previous) : "";
    return panel("取消订单", `${previous}<form class="stack tight" data-action="cancellation">
        <label class="stack tight">取消原因<textarea name="reason" rows="2" maxlength="500" required></textarea></label>
        <button class="button" type="submit">提交取消申请</button><p class="error" role="alert"></p>
    </form>`);
}

function panel(title, body) {
    return `<section class="panel stack"><h2>${title}</h2>${body}</section>`;
}

function stepForm(actions, version = 0) {
    return `<form class="stack tight" data-action="step">
        <input type="hidden" name="version" value="${version}">
        ${actions.map(([step, label], index) => `<button type="submit"
            class="button full ${index === 0 ? "primary" : ""}" value="${step}">${label}</button>`).join("")}
        <p class="error" role="alert"></p>
    </form>`;
}

const payloads = {
    step: (fields, button) => ({ step: button.value, version: Number(fields.get("version")) }),
    proposal: fields => ({ payment: fields.get("payment"), delivery: "MEETUP" }),
    payment: (fields, button) => ({ succeeded: button.value === "success" }),
    cancellation: fields => ({ reason: fields.get("reason") }),
    "cancellation/answer": (fields, button) => ({ requestId: Number(fields.get("requestId")), agree: button.value === "agree" })
};

function bindActions(view, context, id) {
    view.querySelectorAll("[data-action]").forEach(form => {
        submit(form, async (fields, button) => {
            const action = form.dataset.action;
            await api.advance(id, action, payloads[action](fields, button));
            if (form.isConnected) await context.refresh();
        });
    });
    const refresh = view.querySelector("[data-refresh]");
    if (refresh) refresh.onclick = context.refresh;
}
