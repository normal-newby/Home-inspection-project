package ca.inspection.home.inspection.DTO;

import ca.inspection.home.inspection.entity.InspectionField;
import ca.inspection.home.inspection.entity.InspectionRecommendationField;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// displays task + estimated cost
public record ActionList(List<Section> sections, String total, int pricedCount, int itemCount, boolean pricedOnly) {

    public record Item(String finding, String condition, String task, String cost) {}

    public record Section(String place, List<Item> items) {}

    static final String NONE = "—";

    public boolean isEmpty() {
        return sections.isEmpty();
    }

    public boolean hasUnpriced() {
        return pricedCount < itemCount;
    }

    // "3 items", or "2 of 3 items priced" 
    public String countLabel() {
        String items = itemCount == 1 ? "item" : "items";
        return hasUnpriced()
                ? pricedCount + " of " + itemCount + " " + items + " priced"
                : itemCount + " " + items;
    }

    public static ActionList of(List<InspectionField> fields) {
        return of(fields, false);
    }

    // Fields must already be in report order; only recommendations with details are listed.
    public static ActionList of(List<InspectionField> fields, boolean pricedOnly) {
        Map<String, List<Item>> byPlace = new LinkedHashMap<>();
        BigDecimal low = BigDecimal.ZERO;
        BigDecimal high = BigDecimal.ZERO;
        int priced = 0;
        int count = 0;

        for (InspectionField field : fields) {
            if (field.getInspectionFieldDefinition() == null
                    || !"recommendations".equals(field.getInspectionFieldDefinition().getFieldType())) continue;
            InspectionRecommendationField rec = field.getInspectionRecommendationField();
            if (rec == null) continue;

            BigDecimal lower = parseCost(rec.getLower_cost());
            BigDecimal upper = parseCost(rec.getUpper_cost());
            if (lower != null && upper != null && lower.compareTo(upper) > 0) {
                // Typed the wrong way round
                BigDecimal swap = lower;
                lower = upper;
                upper = swap;
            }

            boolean hasCost = lower != null || upper != null;
            if (pricedOnly && !hasCost) continue;

            // Only an upper bound reads as "up to", so it adds nothing to the low end of the total.
            if (hasCost) {
                priced++;
                low = low.add(lower != null ? lower : BigDecimal.ZERO);
                high = high.add(upper != null ? upper : lower);
            }
            count++;

            byPlace.computeIfAbsent(field.getInspectionFieldDefinition().getFieldPlace(), place -> new ArrayList<>())
                    .add(new Item(
                            orNone(field.getInspectionFieldDefinition().getFieldName()),
                            orNone(field.getDisplayValue()),
                            orNone(rec.getTask()),
                            costRange(lower, upper)));
        }

        List<Section> sections = byPlace.entrySet().stream()
                .map(entry -> new Section(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();

        String total = priced == 0 ? NONE : range(low, high);
        return new ActionList(sections, total, priced, count, pricedOnly);
    }

    static String costRange(BigDecimal lower, BigDecimal upper) {
        if (lower == null && upper == null) return NONE;
        if (lower == null) return "Up to " + money(upper);
        if (upper == null) return money(lower);
        return range(lower, upper);
    }

    private static String range(BigDecimal low, BigDecimal high) {
        if (low.compareTo(high) == 0) return money(low);
        return money(low) + " – " + money(high);
    }

    static String money(BigDecimal amount) {
        boolean whole = amount.stripTrailingZeros().scale() <= 0;
        DecimalFormat format = new DecimalFormat(whole ? "#,##0" : "#,##0.00", DecimalFormatSymbols.getInstance(Locale.CANADA));
        return "$" + format.format(amount);
    }

    // "1500", "$1,500" and " 1500.50 " all parse
    static BigDecimal parseCost(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replace("$", "").replace(",", "").trim();
        if (cleaned.isEmpty()) return null;
        try {
            BigDecimal value = new BigDecimal(cleaned);
            return value.signum() < 0 ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String orNone(String value) {
        return value == null || value.isBlank() ? NONE : value.trim();
    }
}
