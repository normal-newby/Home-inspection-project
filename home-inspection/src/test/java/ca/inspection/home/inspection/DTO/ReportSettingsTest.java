package ca.inspection.home.inspection.DTO;

import ca.inspection.home.inspection.entity.InspectionReport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportSettingsTest {

    // The report data page saves these flags, so it has to read them back or the next save clears them.
    @Test
    void of_carriesTheActionListFlags() {
        InspectionReport report = new InspectionReport();
        report.setShowActionList(true);
        report.setActionListPricedOnly(true);

        ReportSettings settings = ReportSettings.of(report);

        assertThat(settings.showActionList()).isTrue();
        assertThat(settings.actionListPricedOnly()).isTrue();
    }
}
