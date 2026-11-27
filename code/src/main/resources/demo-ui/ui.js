const entities = { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };
const art = {
    "高等数学教材（上册）": "book",
    "无线头戴式耳机": "headphones",
    "暖光阅读台灯": "lamp",
    "桌面绿植": "plant"
};
export const statuses = {
    AWAITING_SELLER: "待卖方接受", NEGOTIATING: "待双方确认", AWAITING_PAYMENT: "待付款",
    AWAITING_DELIVERY: "待交付", COMPLETED: "已完成", CANCELLED: "已取消"
};
export const paymentNames = { ONLINE: "线上付款", IN_PERSON: "线下付款" };
export const deliveryNames = { MEETUP: "见面交付", PLATFORM: "平台代交" };

export function escape(value) {
    return String(value ?? "").replace(/[&<>"']/g, character => entities[character]);
}

export function yuan(value) {
    return new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" }).format(value);
}

export function date(value) {
    return value ? new Intl.DateTimeFormat("zh-CN", {
        month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false
    }).format(new Date(value)) : "—";
}

export function artwork(title, detail = false) {
    const style = detail ? "artwork detail-art" : "artwork";
    return Object.hasOwn(art, title)
        ? `<img class="${style}" src="./images/${art[title]}.svg" alt="${escape(title)}">`
        : `<div class="${style} placeholder">暂无图片</div>`;
}

export function optionText(option) {
    return `${paymentNames[option?.payment] ?? "无需付款"} · ${deliveryNames[option?.delivery] ?? "待确认"}`;
}

export function pager(offset, count) {
    if (count < 24 && offset === 0) return "";
    return `<div class="pager">
        <button class="button" type="button" data-offset="${offset - 24}" ${offset === 0 ? "disabled" : ""}>上一页</button>
        <span class="muted">第 ${offset / 24 + 1} 页</span>
        <button class="button" type="button" data-offset="${offset + 24}" ${count < 24 ? "disabled" : ""}>下一页</button>
    </div>`;
}

export function submit(form, handler) {
    const error = form.querySelector(".error");
    form.addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.submitter;
        if (form.dataset.pending) return;
        form.dataset.pending = "true";
        if (button) button.disabled = true;
        if (error) error.textContent = "";
        try {
            await handler(new FormData(form), button);
        } catch (failure) {
            if (error) error.textContent = failure.message;
        } finally {
            delete form.dataset.pending;
            if (button) button.disabled = false;
        }
    });
}
