import { confirmDialog, notify } from "../ui/dialog.js";
const definitionTypes = ["direction", "floorLevel", "room", "task", "time", "cost", "implication"];
let sectionValues; /* = {Structure
    type : list({id, value})
}*/

const recommendationsWrapper = document.querySelector(".recommendations-section-wrapper");
const submitButton = document.getElementById("submit-recommendations-button");
const diagramsButton = document.getElementById("attach-diagrams-button");
const recommendationsPanel = document.querySelector(".recommendations-panel");

let listenersBound = false;

// The field the buttons act on, read at click time so they follow the selected item.
let openFieldId = null;

// Autosave only writes what the inspector changed, and only over a panel whose values finished loading.
let loaded = false;
let edited = false;

recommendationsWrapper.addEventListener("input", markEdited);
recommendationsWrapper.addEventListener("change", markEdited);

function markEdited(e) {
    if (e?.target?.closest?.(".recommendations-add")) return;
    edited = true;
}

function sortByValue(definitions) {
    return [...definitions].sort((a, b) => a.value.localeCompare(b.value));
}

function createOptionButton(definition, type) {
    const btn = document.createElement("button");
    btn.textContent = definition.value;
    btn.dataset.value = definition.value;
    btn.dataset.id = definition.id;
    btn.addEventListener("click", () => {
        btn.classList.toggle("selected");
        edited = true;
    });
    btn.addEventListener("contextmenu", async (e) => {
        // Without this the browser menu opens over the dialog.
        e.preventDefault();

        const confirmed = await confirmDialog(
            "The value is removed from this list for every report, not just this one.",
            { title: `Delete "${definition.value}"?`, confirmLabel: "Delete value", danger: true }
        );
        if (!confirmed) return;

        deleteDefinition(btn);
    })
    return btn;
}

function createCostInputs() {
    const container = document.createElement("div");
    container.classList.add("recommendations-cost-inputs");

    const lowerLabel = document.createElement("label");
    lowerLabel.textContent = "Lower cost";
    const lowerInput = document.createElement("input");
    lowerInput.type = "number";
    lowerInput.min = "0";
    lowerInput.placeholder = "Min";
    lowerInput.dataset.costKey = "lower_cost";
    lowerInput.classList.add("recommendations-cost-input");

    const upperLabel = document.createElement("label");
    upperLabel.textContent = "Upper cost";
    const upperInput = document.createElement("input");
    upperInput.type = "number";
    upperInput.min = "0";
    upperInput.placeholder = "Max";
    upperInput.dataset.costKey = "upper_cost";
    upperInput.classList.add("recommendations-cost-input");

    container.appendChild(lowerLabel);
    container.appendChild(lowerInput);
    container.appendChild(upperLabel);
    container.appendChild(upperInput);

    return container;
}

function createDefaultImplicationToggle() {
    const wrapper = document.createElement("div");
    wrapper.classList.add("default-implication-checkbox");

    const box = document.createElement("input");
    box.type = "checkbox";
    box.id = "default-implication-checkbox";

    const label = document.createElement("label");
    label.htmlFor = "default-implication-checkbox";
    label.textContent = "Save as default implication";

    wrapper.appendChild(box);
    wrapper.appendChild(label);
    return wrapper;
}

// Rendered with the panel, so read it at click time rather than holding a reference.
function saveAsDefaultImplication() {
    return document.getElementById("default-implication-checkbox")?.checked === true;
}

function createImplicationInput() {
    const textarea = document.createElement("textarea");
    textarea.placeholder = "Describe the implication...";
    textarea.dataset.implicationKey = "implication";
    textarea.classList.add("recommendations-implication-input");
    return textarea;
}

function createAddSectionInput() {
    const addContainer = document.createElement("div");
    addContainer.classList.add("recommendations-add");

    const label = document.createElement("div");
    label.classList.add("recommendations-section-label", "recommendations-add-label");
    label.textContent = "Add Definition";

    const definitionInput = document.createElement("input");
    definitionInput.id = "definition-input";
    definitionInput.placeholder = "New value...";

    const selectType = document.createElement("select");
    definitionTypes.forEach(type => {
        if (type === "cost" || type === "implication") return; // Skip these types for adding new definitions
        const option = document.createElement("option");
        option.value = type;
        option.textContent = type.charAt(0).toUpperCase() + type.slice(1);
        selectType.appendChild(option);
    });

    const btn = document.createElement("button");
    btn.textContent = "Add";
    btn.addEventListener("click", () => {
        const value = definitionInput.value.trim();
        if (!value) return;

        const type = selectType.value;
        addDefinition(type, value);
        definitionInput.value = "";
    });

    addContainer.appendChild(label);
    addContainer.appendChild(selectType);
    addContainer.appendChild(definitionInput);
    addContainer.appendChild(btn);
    return addContainer;
}

function renderSections() {
    recommendationsWrapper.innerHTML = "";
    for (let i = 0; i < definitionTypes.length; i++) {

        //Get type of definition
        const type = definitionTypes[i];

        //Create the recommendation section
        const recommendationSection = document.createElement("div");
        recommendationSection.classList.add("recommendations-section");
        recommendationSection.id = "type-" + type;

        //Create label
        const label = document.createElement("div");
        label.classList.add("recommendations-section-label");
        label.textContent = type.charAt(0).toUpperCase() + type.slice(1);

        if (type === "implication") {
            // Sits top-right of the box it applies to.
            const header = document.createElement("div");
            header.classList.add("recommendations-section-header");
            header.appendChild(label);
            header.appendChild(createDefaultImplicationToggle());
            recommendationSection.appendChild(header);
        } else {
            recommendationSection.appendChild(label);
        }

        //Create container for options
        const optionsContainer = document.createElement("div");
        optionsContainer.classList.add("recommendations-options");

        if (type === "cost") {
            optionsContainer.appendChild(createCostInputs());
            optionsContainer.appendChild(createAddSectionInput());
        } else if (type === "implication"){
            optionsContainer.appendChild(createImplicationInput());
        } else {
            // Create container for definitions
            const definitionsContainer = document.createElement("div");
            definitionsContainer.classList.add("recommendations-definitions");

            // Create buttons, lexicographically ordered by value.
            if (sectionValues[type] !== null && sectionValues[type] !== undefined) {
                sortByValue(sectionValues[type]).forEach(definition => {
                    const btn = createOptionButton(definition, type);
                    definitionsContainer.appendChild(btn);
                });
            }
            optionsContainer.appendChild(definitionsContainer);
        }

        recommendationSection.appendChild(optionsContainer);
        recommendationsWrapper.appendChild(recommendationSection);
    };
}

function highLightSelectedButtons(recommendations, definition) {
    const value = recommendations[definition];
    if (value === null || value === undefined) return;

    const section = sectionValues[definition];
    if (!section) return;

    const sectionRoot = document.getElementById("type-" + definition).querySelector(".recommendations-definitions");
    if (!sectionRoot) return;

    const selectedValues = value ? value.split(",").map(v => v.trim()) : [];

    const buttons = sectionRoot.querySelectorAll("button");
    buttons.forEach(btn => {
        btn.classList.toggle("selected", selectedValues.includes(btn.dataset.value));
    });
}

function highlightExistingValues(recommendations) {
    if (!recommendations) return;

    console.log("Highlighting existing values:", recommendations);

    definitionTypes.forEach(definition => {
        if (definition === "cost" || definition === "implication") return; // Skip cost and implication for button highlighting
        highLightSelectedButtons(recommendations, definition);
    });

    // Handle cost inputs separately (lower/upper)
    const costSection = document.getElementById("type-cost");
    if (costSection) {
        const lowerInput = costSection.querySelector('input[data-cost-key="lower_cost"]');
        const upperInput = costSection.querySelector('input[data-cost-key="upper_cost"]');

        if (lowerInput && recommendations.lower_cost !== undefined && recommendations.lower_cost !== null) {
            lowerInput.value = recommendations.lower_cost;
        }
        if (upperInput && recommendations.upper_cost !== undefined && recommendations.upper_cost !== null) {
            upperInput.value = recommendations.upper_cost;
        }
    }

    const implicationSection = document.getElementById("type-implication").querySelector('textarea[data-implication-key="implication"]');
    if (implicationSection && recommendations.implication) {
        implicationSection.value = recommendations.implication;
    }
}

function collectRecommendationsFromUI() {
    const payload = {};

    definitionTypes.forEach(definition => {
        if (definition === "cost" || definition === "implication") return;

        const sectionRoot = document.getElementById("type-" + definition).querySelector(".recommendations-definitions");
        if (!sectionRoot) return;

        const selected = Array.from(sectionRoot.querySelectorAll("button.selected"));
        payload[definition] = selected.length > 0 ?
            selected.map(btn => btn.dataset.value).join(", ") : null;
    });

    // Cost is stored as two separate fields (lower_cost and upper_cost)
    const costSection = document.getElementById("type-cost");
    if (costSection) {
        const lowerInput = costSection.querySelector('input[data-cost-key="lower_cost"]');
        const upperInput = costSection.querySelector('input[data-cost-key="upper_cost"]');

        payload.lower_cost = lowerInput && lowerInput.value.trim() !== "" ? lowerInput.value.trim() : null;
        payload.upper_cost = upperInput && upperInput.value.trim() !== "" ? upperInput.value.trim() : null;
    }

    const implicationSection = document.getElementById("type-implication").querySelector('textarea[data-implication-key="implication"]');
    payload.implication = implicationSection && implicationSection.value.trim() !== "" ? implicationSection.value.trim() : null;

    return payload;
}

function submitRecommendations(fieldId, saveAsDefault = false) {
    const payload = collectRecommendationsFromUI();
    edited = false;

    console.log(payload);

    return fetch(`/api/fields/${fieldId}/recommendations?saveAsDefaultImplication=${saveAsDefault}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
    })
    .then(response => {
        if (!response.ok) {
            return response.text().then(text => {
                throw new Error(`Failed to save recommendations: ${response.status} ${text}`);
            });
        }
        return response.json();
    })
    .then(saved => {
        notify("Recommendations saved");
        highlightExistingValues(saved);
    })
    .catch(error => {
        edited = true;
        console.error(error);
        notify(`Could not save recommendations: ${error.message}`, { error: true });
    });
}

export async function setUpRecommendationsPanel(fieldId) {
    openFieldId = fieldId;
    loaded = false;
    edited = false;

    await getSectionsConfig();
    renderSections();

    if (!listenersBound) {
        listenersBound = true;

        submitButton.addEventListener("click", () => {
            submitRecommendations(openFieldId, saveAsDefaultImplication());
        });
    }

    fetch(`/api/fields/${fieldId}/recommendations`)
    .then(response => {
        if (!response.ok) {
            return response.text().then(text => {
                throw new Error(`Failed to load recommendations: ${response.status} ${text}`);
            });
        }
        // An item with no recommendation yet comes back as an empty body.
        return response.text().then(text => text ? JSON.parse(text) : null);
    })
    .then(recommendations => {
        if (openFieldId !== fieldId) return;
        highlightExistingValues(recommendations);
        loaded = true;
    })
    .catch(error => {
        console.error(error);
    });
}

async function getSectionsConfig(){
    await fetch(`/api/recommendation-definition`, {
        method: "GET",
        headers: { "Content-Type": "application/json" }
    })
    .then(response => {
        if (!response.ok) {
            console.log("Failed to fetch definitions");
        }
        return response.json();
    })
    .then(sections => {
        sectionValues = sections;
    })
    .catch(error => {
        console.log(error)
    });
}

function appendDefinitionToList(type, definition){
    const definitionsContainer = document.getElementById("type-" + type).querySelector(".recommendations-definitions");
    if (!definitionsContainer) return;

    const btn = createOptionButton(definition, type);

    // Keep the lexicographical order when new items created
    const existing = Array.from(definitionsContainer.querySelectorAll("button"));
    const nextSibling = existing.find(other => definition.value.localeCompare(other.dataset.value) < 0);
    if (nextSibling) {
        definitionsContainer.insertBefore(btn, nextSibling);
    } else {
        definitionsContainer.appendChild(btn);
    }
}

async function addDefinition(type, value){
    const body = {
        type: type,
        value, value
    };

    const res = await fetch(`/api/recommendation-definition`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body)
    })
    if (!res.ok) {
        console.log("failed to add definition");
        return;
    }
    const definition = await res.json();
    console.log(definition);
    appendDefinitionToList(type, definition);
}

function deleteDefinition(button){
    fetch(`/api/recommendation-definition/${button.dataset.id}`, {
        method: "DELETE",
        headers: { "Content-Type": "application/json" },
    })
    .then(res => {
        if (!res.ok) throw new Error(res.status);
        button.remove();
    })
    .catch(error => {
        console.error(error);
        notify("Could not delete that value.", { error: true });
    });
}
// --- Supporting diagrams ---

const DIAGRAMS_URI = "/api/recommendation-diagrams";

export async function setUpDiagramsButton(fieldId) {
    if (!diagramsButton) return;

    openFieldId = fieldId;
    diagramsButton.textContent = "Diagrams";

    if (!diagramsButton.dataset.bound) {
        diagramsButton.dataset.bound = "true";
        diagramsButton.addEventListener("click", () => openDiagramPicker());
    }

    try {
        const res = await fetch(`${DIAGRAMS_URI}/field/${fieldId}`);
        if (!res.ok) return;

        const attached = await res.json().catch(() => null);
        const count = attached?.diagramIds?.length ?? 0;
        if (count > 0) diagramsButton.textContent = `Diagrams (${count})`;
    } catch (error) {
        console.error("Could not read attached diagrams:", error);
    }
}

export async function saveRecommendationsIfOpen() {
    if (!openFieldId || recommendationsPanel.hidden || !loaded || !edited) return;
    await submitRecommendations(openFieldId, saveAsDefaultImplication());
}

async function openDiagramPicker() {
    if (!openFieldId) return;

    await saveRecommendationsIfOpen();

    const returnTo = window.location.pathname + window.location.search;
    window.location.href = `recommendation_diagrams.html?fieldId=${encodeURIComponent(openFieldId)}`
        + `&returnTo=${encodeURIComponent(returnTo)}`;
}
