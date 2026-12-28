// SPDX-License-Identifier: GPL-3.0-or-later
// Use Anki's Deck Options add-on API. The page handles preset switching,
// cloning, Save, Discard, sync metadata, and the undo transaction.
async function addRwkvOptions(labels, installed) {
    const page = await globalThis.$deckOptions;
    if (!page || globalThis.updateRwkvModels) return;
    const key = "jschoreels.rwkv";
    const curve = "rwkv_review_enabled";
    const instant = "rwkv_review_instant_order_enabled";
    const store = page.auxData();
    page.addHtmlAddon(
        `
        <section id="rwkv" style="scroll-margin-top:6rem;padding:0.75rem 0">
            <h4>RWKV</h4>
            <p data-label="description"></p>
            <label style="display:block">RWKV
                <select class="form-select" style="width:100%;min-height:44px" id="rwkv-mode">
                    <option value="0" data-label="off"></option>
                    <option value="1" data-label="curve"></option>
                    <option value="2" data-label="instant"></option>
                    <option value="3" data-label="both"></option>
                </select>
            </label>
            <p id="rwkv-warning" role="alert" hidden></p>
            <div id="rwkv-settings"></div>
            <p style="margin-top:1rem" role="status" id="rwkv-status"></p>
            <a href="ankidroid://rwkv/import" data-label="import" class="btn btn-outline-primary"></a>
            <p style="margin-top:0.75rem" data-label="hint"></p>
        </section>`,
        () => {
            const panel = document.getElementById("rwkv");
            for (const element of panel.querySelectorAll("[data-label]")) {
                element.textContent = labels[element.dataset.label];
            }
            const mode = panel.querySelector("select");
            const warning = panel.querySelector("#rwkv-warning");
            warning.textContent = labels.fallback;
            const settings = panel.querySelector("#rwkv-settings");
            const fields = [
                ["min_elapsed_secs", "seconds", 30, 2],
                ["min_intervening_reviews", "reviews", 5, 2],
                ["enforce_grade_order", "order", true, 1],
                ["first_review_elapsed_from_card_creation", "creation", true, 3],
            ];
            function change(values) {
                store.update(data => {
                    const options = { ...data[key], ...values };
                    for (const name of Object.keys(values)) {
                        if (values[name] === undefined) delete options[name];
                    }
                    const result = { ...data };
                    if (Object.keys(options).length) result[key] = options;
                    else delete result[key];
                    return result;
                });
            }
            const controls = fields.map(([suffix, label, initial, mask]) => {
                const name = "rwkv_review_" + suffix;
                const row = document.createElement("label");
                row.style.cssText =
                    "display:flex;align-items:center;gap:0.75rem;min-height:48px;justify-content:space-between";
                const input = document.createElement("input");
                const numeric = typeof initial === "number";
                input.type = numeric ? "number" : "checkbox";
                if (numeric) {
                    input.min = "0";
                    input.max = "4294967295";
                    input.style.width = "6em";
                }
                row.append(labels[label], input);
                settings.append(row);
                input.onchange = () => {
                    const value = numeric ? input.valueAsNumber : input.checked;
                    if (numeric && (!input.validity.valid || !Number.isInteger(value))) {
                        render();
                        return;
                    }
                    change({ [name]: value === initial ? undefined : value });
                };
                return (options, selected) => {
                    row.style.display = selected & mask ? "flex" : "none";
                    input[numeric ? "value" : "checked"] = options[name] ?? initial;
                };
            });
            mode.onchange = () => {
                const selected = Number(mode.value);
                change({
                    [curve]: selected & 1 ? true : undefined,
                    [instant]: selected & 2 ? true : undefined,
                });
            };
            let current;
            function render() {
                const options = current[key] || {};
                const selected = (options[curve] ? 1 : 0) | (options[instant] ? 2 : 0);
                mode.value = String(selected);
                for (const option of mode.options)
                    option.disabled = Boolean(Number(option.value) & ~installed);
                warning.hidden = !(selected & ~installed);
                const status = bit => (installed & bit ? labels.ready : labels.missing);
                panel.querySelector("#rwkv-status").textContent =
                    "SM195TH · " + status(1) + "   /   SM205SIO · " + status(2);
                for (const update of controls) update(options, selected);
            }
            globalThis.updateRwkvModels = value => {
                installed = value;
                render();
            };
            return store.subscribe(data => {
                current = data;
                render();
            });
        },
    );
}
