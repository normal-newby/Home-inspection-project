package ca.inspection.home.inspection.service;

import ca.inspection.home.inspection.entity.InspectionField;
import ca.inspection.home.inspection.entity.InspectionFieldDefinition;
import ca.inspection.home.inspection.entity.InspectionFieldDefinitionValue;
import ca.inspection.home.inspection.entity.InspectionRecommendationField;
import ca.inspection.home.inspection.entity.InspectionReport;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiServiceTest {

    private final GeminiService service = new GeminiService();

    @Test
    void buildPrompt_appliancesGetTheirOwnSectionAfterInterior() {
        InspectionReport report = new InspectionReport();
        report.getFields().add(described("Appliances", "Refrigerator"));
        report.getFields().add(described("Appliances", "Dishwasher"));
        report.getFields().add(described("Appliances", InspectionFieldDefinitionValue.BLANK_ITEM));
        report.getFields().add(flagged("Appliances|Dishwasher", "Leaking at door seal"));
        report.getFields().add(flagged("Floors|General", "Loose floor tiles"));

        String prompt = service.buildPrompt(report);
        String interior = prompt.substring(prompt.indexOf("\nINTERIOR:"), prompt.indexOf("\nAPPLIANCES:"));
        String appliances = prompt.substring(prompt.indexOf("\nAPPLIANCES:"));

        assertThat(interior).contains("Loose floor tiles").doesNotContain("Leaking at door seal");
        assertThat(appliances)
                .contains("Appliances present: Dishwasher, Refrigerator")
                .contains("Appliance: Dishwasher | Issue: Leaking at door seal");
        assertThat(appliances).doesNotContain(InspectionFieldDefinitionValue.BLANK_ITEM);
    }

    @Test
    void buildPrompt_appliancesWithNoIssuesAreReportedGood() {
        InspectionReport report = new InspectionReport();
        report.getFields().add(described("Appliances", "Range"));

        String prompt = service.buildPrompt(report);

        assertThat(prompt.substring(prompt.indexOf("\nAPPLIANCES:")))
                .contains("Appliances present: Range")
                .contains("No significant issues flagged");
    }

    @Test
    void buildPrompt_noApplianceFields_omitsSection() {
        InspectionReport report = new InspectionReport();
        report.getFields().add(flagged("Floors|General", "Loose floor tiles"));

        assertThat(service.buildPrompt(report)).doesNotContain("\nAPPLIANCES:");
    }

    private static InspectionField described(String name, String value) {
        InspectionField field = field(name, "description");
        InspectionFieldDefinitionValue v = new InspectionFieldDefinitionValue();
        v.setValue(value);
        field.setSelectedValue(v);
        return field;
    }

    private static InspectionField flagged(String name, String task) {
        InspectionField field = field(name, "recommendations");
        field.setIncludeInSummary(true);
        InspectionRecommendationField r = new InspectionRecommendationField();
        r.setTask(task);
        field.setInspectionRecommendationField(r);
        return field;
    }

    private static InspectionField field(String name, String type) {
        InspectionFieldDefinition def = new InspectionFieldDefinition();
        def.setFieldName(name);
        def.setFieldPlace("interior");
        def.setFieldType(type);
        InspectionField field = new InspectionField();
        field.setId(UUID.randomUUID()); // fields live in a HashSet keyed partly on id
        field.setInspectionFieldDefinition(def);
        return field;
    }
}
