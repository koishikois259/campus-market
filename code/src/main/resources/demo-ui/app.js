import { api } from "./api.js";
import { marketPage, productPage } from "./catalog.js";
import { publishPage, reviewPage } from "./listings.js";
import { orderPage, tradesPage } from "./trades.js";
import { escape } from "./ui.js";

const view = document.querySelector("#view");
const persona = document.querySelector("#persona");
const announcement = document.querySelector("#announcement");
let viewer;
let version = 0;
let announcementTimer;

function announce(message) {
    clearTimeout(announcementTimer);
    announcement.textContent = message;
    announcementTimer = setTimeout(() => { announcement.textContent = ""; }, 4500);
}

async function render() {
    const current = ++version;
    const [page, id] = (location.hash.slice(1) || "market").split("/");
    const nav = { product: "market", order: "orders" }[page] ?? page;
    document.querySelector('[data-nav="publish"]').hidden = viewer.persona !== "SELLER";
    document.querySelector('[data-nav="review"]').hidden = viewer.persona !== "ADMIN";
    document.querySelectorAll("[data-nav]").forEach(link => {
        if (link.dataset.nav === nav) link.setAttribute("aria-current", "page");
        else link.removeAttribute("aria-current");
    });
    view.setAttribute("aria-busy", "true");
    const context = {
        viewer,
        announce,
        refresh: render,
        show(html, bind) {
            if (current !== version) return;
            view.innerHTML = html;
            if (bind) bind(view);
        }
    };
    try {
        if (page === "product" && id) await productPage(context, id);
        else if (page === "order" && id) await orderPage(context, id);
        else if (page === "orders") await tradesPage(context);
        else if (page === "publish" && viewer.persona === "SELLER") publishPage(context);
        else if (page === "review" && viewer.persona === "ADMIN") await reviewPage(context);
        else await marketPage(context);
    } catch (failure) {
        context.show(`<div class="panel stack"><h1>暂时无法打开此页面</h1>
            <p class="error" role="alert">${escape(failure.message)}</p>
            <div class="controls"><a class="button" href="#market">返回商品广场</a>
            <button type="button" class="button" data-retry>重试</button></div></div>`,
        area => { area.querySelector("[data-retry]").onclick = render; });
    } finally {
        if (current === version) view.setAttribute("aria-busy", "false");
    }
}

window.addEventListener("hashchange", () => {
    if (!viewer) return;
    window.scrollTo(0, 0);
    render();
});

persona.addEventListener("change", async () => {
    persona.disabled = true;
    try {
        viewer = await api.switchViewer(persona.value);
        announce(`已切换为${viewer.label}（${viewer.role}）`);
        if ((location.hash === "#publish" && viewer.persona !== "SELLER")
            || (location.hash === "#review" && viewer.persona !== "ADMIN")) {
            location.hash = "#market";
        } else {
            await render();
        }
    } catch (failure) {
        persona.value = viewer.persona;
        announce(failure.message);
    } finally {
        persona.disabled = false;
    }
});

try {
    viewer = await api.viewer();
    persona.value = viewer.persona;
    persona.disabled = false;
    await render();
} catch (failure) {
    view.innerHTML = `<div class="panel stack"><h1>演示服务暂不可用</h1>
        <p class="error" role="alert">${escape(failure.message)}</p>
        <div><button class="button" type="button">重新加载</button></div></div>`;
    view.querySelector("button").onclick = () => location.reload();
    view.setAttribute("aria-busy", "false");
}
