// Runs only on an explicit request in an isolated LinkPage. Only a boolean crosses back to Android.
((size, dark) => {
    const key = Symbol.for("moksha.reader");
    const current = document[key];
    if (!size) {
        current?.remove();
        return false;
    }

    // Desktop pages sometimes start zoomed out to fit their full width.
    const pixels = size / (window.visualViewport?.scale || 1);
    if (current) {
        if (current.dialog.open && current.host.isConnected) {
            current.dialog.style.fontSize = pixels + "px";
            return true;
        }
        current.remove();
        return false;
    }
    if (!document.body || document.contentType !== "text/html") return false;

    // Score a single article, then a main region, then an unmarked essay. Do not join a feed of
    // short previews or count the text of links as prose. Bound work even on a very long page.
    let nodes = 0, characters = 0;
    const skip = "script,style,noscript,template,svg,canvas,iframe,object,video,audio,nav,aside,footer," +
        "form,input,select,button,textarea,dialog,[hidden],[inert],[aria-hidden=true],[role=navigation]," +
        "[role=banner],[role=dialog],[role=complementary],[contenteditable]";
    const body = { blocks: [], score: 0 };
    const articles = [], regions = [];
    function visit(element, region, block, linked, depth) {
        if (++nodes > 16000 || depth > 64 || element.matches(skip)) return;
        const style = getComputedStyle(element);
        if (style.display === "none" || style.visibility !== "visible" || style.opacity === "0" ||
            style.contentVisibility === "hidden") return;
        const tag = element.localName;
        if (element.matches("article,[itemprop~=articleBody],main,[role=main]")) {
            const group = element.matches("article,[itemprop~=articleBody]") ? articles : regions;
            region = { blocks: [], score: 0, parent: region };
            group.push(region);
            block = null;
        }
        if (/^(h[1-6]|p|li|pre|blockquote)$/.test(tag) && block?.tag !== "pre") {
            block = { tag, text: "" };
            for (let r = region; r; r = r.parent) r.blocks.push(block);
        }
        if (tag === "br" && block) block.text += "\n";
        linked ||= tag === "a";
        for (let child = element.firstChild; child; child = child.nextSibling) {
            if (nodes > 16000 || characters > 160000) return;
            if (child.nodeType === 1) {
                visit(child, region, block, linked, depth + 1);
                continue;
            }
            nodes++;
            if (child.nodeType === 3 && block) {
                const text = child.data;
                characters += text.length;
                if (characters > 160000) return;
                block.text += block.tag === "pre" ? text : text.replace(/\s+/g, " ");
                if (!linked && /^(p|blockquote|li)$/.test(block.tag)) {
                    const length = text.trim().length;
                    for (let r = region; r; r = r.parent) r.score += length;
                }
            }
        }
    }
    visit(document.body, body, null, false, 0);
    if (nodes > 16000 || characters > 160000) return false;
    const best = group => group.reduce((a, b) => b.score > a.score ? b : a, { score: 0 });
    let article = best(articles);
    if (article.score < 180 && articles.length < 2) article = best(regions);
    if (article.score < 180 && articles.length < 2 && regions.length < 2) article = body;
    if (article.score < 180 || article.blocks.length > 800) return false;

    // A modal isolates scrolling and focus without rewriting the site's DOM or its history.
    // Create only fixed elements with plain text. No attributes, markup or URLs from the page.
    const host = document.createElement("div");
    const dialog = document.createElement("dialog");
    if (!dialog.showModal) return false;
    const shadow = host.attachShadow({ mode: "closed" });
    shadow.append(dialog);
    dialog.style.cssText = "position:fixed;inset:0;margin:0;border:0;padding:0;width:100%;height:100%;" +
        "max-width:none;max-height:none;overscroll-behavior:contain;overflow:auto;" +
        "font:normal 1em/1.6 serif;overflow-wrap:anywhere;text-align:start;letter-spacing:normal;" +
        (dark ? "background:#191a1b;color:#ece8de" : "background:#fffdf8;color:#282622");
    dialog.style.fontSize = pixels + "px";
    const column = document.createElement("article");
    column.style.cssText = "max-width:35em;margin:auto;padding:1.4em 1.1em 7em";
    dialog.append(column);
    const heading = article.blocks.find(b => b.tag === "h1" && b.text.trim());
    const title = (heading?.text || document.title).trim().slice(0, 350);
    function add(tag, text) {
        const el = document.createElement(tag);
        el.dir = "auto";
        el.textContent = text;
        column.append(el);
        return el;
    }
    if (title) add("h1", title).style.cssText = "font-size:1.65em;line-height:1.18;margin:0 0 .8em";
    for (const block of article.blocks) {
        const text = block.text.trim();
        if (!text || block === heading) continue;
        if (block.tag.startsWith("h")) {
            add("h2", text).style.cssText = "font-size:1.22em;line-height:1.3;margin:1.5em 0 .55em";
        } else if (block.tag === "pre") {
            add("pre", text).style.cssText = "white-space:pre-wrap;font-size:.88em";
        } else {
            const p = add("p", block.tag === "li" ? "• " + text : text);
            p.style.cssText = "white-space:pre-line;margin:0 0 1em";
            if (block.tag === "blockquote") p.style.fontStyle = "italic";
        }
    }
    const remove = () => {
        window.removeEventListener("pagehide", remove);
        delete document[key];
        dialog.close();
        host.remove();
    };
    dialog.addEventListener("cancel", event => event.preventDefault());
    document.body.append(host);
    try {
        dialog.showModal();
        document[key] = { host, dialog, remove };
        window.addEventListener("pagehide", remove);
        return true;
    } catch {
        remove();
        return false;
    }
})
