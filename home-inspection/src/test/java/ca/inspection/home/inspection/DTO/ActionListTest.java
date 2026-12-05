package ca.inspection.home.inspection.DTO;

import ca.inspection.home.inspection.entity.InspectionField;
import ca.inspection.home.inspection.entity.InspectionFieldDefinition;
import ca.inspection.home.inspection.entity.InspectionRecommendationField;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ActionListTest {

    private static InspectionField field(String place, String type, String name, String condition) {
        InspectionFieldDefinition definition = new InspectionFieldDefinition();
        definition.setId(UUID.randomUUID());
        definition.setFieldPlace(place);
        definition.setFieldType(type);
        definition.setFieldName(name);

        InspectionField field = new InspectionField();
        field.setId(UUID.randomUUID());
        field.setInspectionFieldDefinition(definition);
        field.setConditionName(condition);
        return field;
    }

    private static InspectionField recommendation(String place, String name, String task, String lower, String upper) {
        InspectionField field = field(place, "recommendations", name, "Damaged");
        InspectionRecommendationField rec = new InspectionRecommendationField();
        rec.setTask(task);
        rec.setLower_cost(lower);
        rec.setUpper_cost(upper);
        field.setInspectionRecommendationField(rec);
        return field;
    }

    @Test
    void of_listsOnlyRecommendationsWithDetails_groupedByPlaceInOrder() {
        InspectionField description = field("roofing", "description", "Material", "Asphalt");
        InspectionField bare = field("roofing", "recommendations", "Flashing", "Loose");
        InspectionField shingles = recommendation("roofing", "Shingles", "Replace", "100", "200");
        InspectionField panel = recommendation("electrical", "Panel", "Service", "50", null);

        ActionList list = ActionList.of(List.of(description, bare, shingles, panel));

        assertThat(list.sections()).extracting(ActionList.Section::place)
                .containsExactly("roofing", "electrical");
        assertThat(list.sections().get(0).items())
                .containsExactly(new ActionList.Item("Shingles", "Damaged", "Replace", "$100 – $200"));
        assertThat(list.itemCount()).isEqualTo(2);
    }

    @Test
    void of_includesRecommendationsLeftOutOfTheSummary() {
        InspectionField notInSummary = recommendation("roofing", "Shingles", "Replace", "100", null);
        notInSummary.setIncludeInSummary(false);

        assertThat(ActionList.of(List.of(notInSummary)).isEmpty()).isFalse();
    }

    @Test
    void of_sumsLowAndHighEnds() {
        ActionList list = ActionList.of(List.of(
                recommendation("roofing", "A", "t", "1000", "2000"),
                recommendation("roofing", "B", "t", "500", null),       // fixed price: adds to both ends
                recommendation("roofing", "C", "t", null, "300"),       // "up to": adds to the high end only
                recommendation("roofing", "D", "t", null, null)));      // unpriced: left out

        assertThat(list.total()).isEqualTo("$1,500 – $2,800");
        assertThat(list.pricedCount()).isEqualTo(3);
        assertThat(list.itemCount()).isEqualTo(4);
        assertThat(list.hasUnpriced()).isTrue();
        assertThat(list.countLabel()).isEqualTo("3 of 4 items priced");
    }

    @Test
    void of_sameLowAndHighTotal_showsOneFigure() {
        ActionList list = ActionList.of(List.of(recommendation("roofing", "A", "t", "250", "250")));

        assertThat(list.total()).isEqualTo("$250");
        assertThat(list.sections().get(0).items().get(0).cost()).isEqualTo("$250");
        assertThat(list.countLabel()).isEqualTo("1 item");
    }

    @Test
    void of_boundsTypedBackwards_areSwapped() {
        ActionList list = ActionList.of(List.of(recommendation("roofing", "A", "t", "900", "100")));

        assertThat(list.sections().get(0).items().get(0).cost()).isEqualTo("$100 – $900");
        assertThat(list.total()).isEqualTo("$100 – $900");
    }

    @Test
    void of_nothingPriced_showsADash() {
        ActionList list = ActionList.of(List.of(recommendation("roofing", "A", null, null, " ")));

        assertThat(list.total()).isEqualTo(ActionList.NONE);
        ActionList.Item item = list.sections().get(0).items().get(0);
        assertThat(item.cost()).isEqualTo(ActionList.NONE);
        assertThat(item.task()).isEqualTo(ActionList.NONE);
    }

    @Test
    void of_pricedOnly_leavesOutItemsWithoutAUsableCost() {
        ActionList list = ActionList.of(List.of(
                recommendation("roofing", "A", "t", "100", null),
                recommendation("roofing", "B", "t", null, null),
                recommendation("roofing", "C", "t", "call for quote", null),
                recommendation("exterior", "D", "t", null, null)), true);

        assertThat(list.sections()).hasSize(1);
        assertThat(list.sections().get(0).items()).extracting(ActionList.Item::finding).containsExactly("A");
        assertThat(list.hasUnpriced()).isFalse();
        assertThat(list.total()).isEqualTo("$100");
        assertThat(list.pricedOnly()).isTrue();
    }

    @Test
    void of_pricedOnly_nothingPriced_isEmpty() {
        assertThat(ActionList.of(List.of(recommendation("roofing", "A", "t", null, null)), true).isEmpty()).isTrue();
    }

    @Test
    void of_noRecommendations_isEmpty() {
        assertThat(ActionList.of(List.of(field("roofing", "description", "Material", "Asphalt"))).isEmpty()).isTrue();
    }

    @Test
    void costRange_upperOnly_readsAsUpTo() {
        assertThat(ActionList.costRange(null, new BigDecimal("400"))).isEqualTo("Up to $400");
    }

    @Test
    void parseCost_acceptsCurrencyFormatting_rejectsJunk() {
        assertThat(ActionList.parseCost("$1,500")).isEqualByComparingTo("1500");
        assertThat(ActionList.parseCost(" 99.5 ")).isEqualByComparingTo("99.5");
        assertThat(ActionList.parseCost("call for quote")).isNull();
        assertThat(ActionList.parseCost("-5")).isNull();
        assertThat(ActionList.parseCost("")).isNull();
        assertThat(ActionList.parseCost(null)).isNull();
    }

    @Test
    void money_keepsCentsOnlyWhenThereAreSome() {
        assertThat(ActionList.money(new BigDecimal("1500.00"))).isEqualTo("$1,500");
        assertThat(ActionList.money(new BigDecimal("1500.5"))).isEqualTo("$1,500.50");
    }
}
