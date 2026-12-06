package ca.inspection.home.inspection.service;

import ca.inspection.home.inspection.DTO.BookingDetails;
import ca.inspection.home.inspection.DTO.BookingList;
import ca.inspection.home.inspection.DTO.BookingListItem;
import ca.inspection.home.inspection.DTO.BookingRow;
import ca.inspection.home.inspection.DTO.ClientRow;
import ca.inspection.home.inspection.DTO.InvoiceRow;
import ca.inspection.home.inspection.DTO.InvoiceAmount;
import ca.inspection.home.inspection.entity.BookingStatus;
import ca.inspection.home.inspection.entity.Client;
import ca.inspection.home.inspection.entity.InspectionBookings;
import ca.inspection.home.inspection.entity.InspectionReport;
import ca.inspection.home.inspection.entity.InspectorProfile;
import ca.inspection.home.inspection.entity.Invoice;
import ca.inspection.home.inspection.repository.InspectionBookingsRepository;
import ca.inspection.home.inspection.repository.InspectionImagesRepository;
import ca.inspection.home.inspection.repository.InspectionReportsRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class InspectionBookingsServiceTest {

    @Mock
    private InspectionBookingsRepository inspectionBookingsRepository;

    @Mock
    private InspectorProfileService inspectorProfileService;

    @Mock
    private InspectionReportsRepository inspectionReportsRepository;

    @Mock
    private GoogleCalendarService googleCalendarService;

    @Mock
    private InspectionImagesRepository inspectionImagesRepository;

    @Mock
    private InspectionImagesService inspectionImagesService;

    @Mock
    private ca.inspection.home.inspection.repository.InvoiceRepository invoiceRepository;

    @Mock
    private ca.inspection.home.inspection.repository.ClientRepository clientRepository;

    @InjectMocks
    private InspectionBookingsService inspectionBookingsService;

    // BUILD INVOICE AMOUNT

    @Test
    void buildInvoiceAmount_singleInvoice_calculatesTaxesCorrectly() {
        Invoice invoice = new Invoice(UUID.randomUUID(), "Inspection", new BigDecimal("500.00"), null);

        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(invoice), false);

        assertThat(result.getSubtotal()).isEqualByComparingTo("500.00");
        assertThat(result.getHst()).isEqualByComparingTo("40.00");
        assertThat(result.getGst()).isEqualByComparingTo("25.00");
        assertThat(result.getTotal()).isEqualByComparingTo("565.00");
    }

    @Test
    void buildInvoiceAmount_multipleInvoices_summedBeforeTax() {
        Invoice a = new Invoice(UUID.randomUUID(), "Home Inspection", new BigDecimal("400.00"), null);
        Invoice b = new Invoice(UUID.randomUUID(), "Radon Test", new BigDecimal("100.00"), null);

        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(a, b), false);

        assertThat(result.getSubtotal()).isEqualByComparingTo("500.00");
        assertThat(result.getTotal()).isEqualByComparingTo("565.00");
    }

    @Test
    void buildInvoiceAmount_lineWithNoFee_isSkippedInsteadOfThrowing() {
        Invoice a = new Invoice(UUID.randomUUID(), "Home Inspection", new BigDecimal("500.00"), null);
        Invoice blank = new Invoice(UUID.randomUUID(), "Radon Test", null, null);

        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(a, blank), false);

        assertThat(result.getSubtotal()).isEqualByComparingTo("500.00");
        assertThat(result.getTotal()).isEqualByComparingTo("565.00");
    }

    @Test
    void buildInvoiceAmount_emptyList_returnsZero() {
        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(), false);

        assertThat(result.getSubtotal()).isEqualByComparingTo("0.00");
        assertThat(result.getTotal()).isEqualByComparingTo("0.00");
    }

    @Test
    void buildInvoiceAmount_fractionalCents_roundsHalfUp() {
        // 333.33 * 0.08 = 26.6664 -> 26.67, * 0.05 = 16.6665 -> 16.67
        Invoice invoice = new Invoice(UUID.randomUUID(), "Inspection", new BigDecimal("333.33"), null);

        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(invoice), false);

        assertThat(result.getHst()).isEqualByComparingTo("26.67");
        assertThat(result.getGst()).isEqualByComparingTo("16.67");
    }

    @Test
    void buildInvoiceAmount_taxRemoved_chargesTheSubtotalOnly() {
        Invoice invoice = new Invoice(UUID.randomUUID(), "Inspection", new BigDecimal("500.00"), null);

        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(invoice), true);

        assertThat(result.getSubtotal()).isEqualByComparingTo("500.00");
        assertThat(result.getHst()).isEqualByComparingTo("0.00");
        assertThat(result.getGst()).isEqualByComparingTo("0.00");
        assertThat(result.getTotal()).isEqualByComparingTo("500.00");
    }

    @Test
    void buildInvoiceAmount_taxRemovedWithNoInvoices_isZero() {
        InvoiceAmount result = inspectionBookingsService.buildInvoiceAmount(List.of(), true);

        assertThat(result.getTotal()).isEqualByComparingTo("0.00");
    }

    // CREATE BOOKING

    @Test
    void createBooking_validBooking_savesAndLinksReport() {
        InspectionBookings booking = new InspectionBookings();
        InspectorProfile profile = new InspectorProfile();
        profile.setSummaryLetterBody("summary body");

        when(inspectorProfileService.getAndUpdateNumber()).thenReturn(42);
        when(inspectorProfileService.getProfile()).thenReturn(profile);
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));

        InspectionBookings result = inspectionBookingsService.createBooking(booking);

        assertThat(result).isEqualTo(booking);
        assertThat(result.getInspectionNumber()).isEqualTo(42);
        assertThat(result.getInspectionReport()).isNotNull();
        assertThat(result.getInspectionReport().getInspectionBooking()).isEqualTo(booking);
        assertThat(result.getInspectionReport().getSummary()).isEqualTo("summary body");
        verify(inspectionBookingsRepository).save(booking);
        verify(inspectionReportsRepository).save(any(InspectionReport.class));
    }

    @Test
    void createBooking_withInvoices_setsBookingReferenceOnEachInvoice() {
        InspectionBookings booking = new InspectionBookings();
        Invoice invoice1 = new Invoice();
        Invoice invoice2 = new Invoice();
        booking.setInvoices(List.of(invoice1, invoice2));

        when(inspectorProfileService.getAndUpdateNumber()).thenReturn(1);
        when(inspectorProfileService.getProfile()).thenReturn(new InspectorProfile());
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));

        inspectionBookingsService.createBooking(booking);

        // Without this, cascade-save writes invoices with a null booking_id.
        assertThat(invoice1.getBookings()).isEqualTo(booking);
        assertThat(invoice2.getBookings()).isEqualTo(booking);
    }

    @Test
    void createBooking_storesTheInspectionDate() {
        InspectionBookings booking = new InspectionBookings();
        booking.setMonth("March");
        booking.setDay(14);
        booking.setYear(2026);

        when(inspectorProfileService.getAndUpdateNumber()).thenReturn(1);
        when(inspectorProfileService.getProfile()).thenReturn(new InspectorProfile());
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));

        inspectionBookingsService.createBooking(booking);

        assertThat(booking.getInspectionDate()).isEqualTo(LocalDate.of(2026, 3, 14));
    }

    @Test
    void createBooking_impossibleDate_isRejectedBeforeAnythingIsSaved() {
        InspectionBookings booking = new InspectionBookings();
        booking.setMonth("February");
        booking.setDay(30);
        booking.setYear(2026);

        assertThatThrownBy(() -> inspectionBookingsService.createBooking(booking))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a valid date");

        verify(inspectionBookingsRepository, never()).save(any());
        verify(inspectorProfileService, never()).getAndUpdateNumber();
    }

    @Test
    void createBooking_calendarReturnsEventId_storesItOnTheBooking() {
        InspectionBookings booking = new InspectionBookings();

        when(inspectorProfileService.getAndUpdateNumber()).thenReturn(7);
        when(inspectorProfileService.getProfile()).thenReturn(new InspectorProfile());
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));
        when(googleCalendarService.syncBooking(booking)).thenReturn("google-event-1");

        InspectionBookings result = inspectionBookingsService.createBooking(booking);

        assertThat(result.getGoogleEventId()).isEqualTo("google-event-1");
        // Once for the booking itself, once to record the event id.
        verify(inspectionBookingsRepository, times(2)).save(booking);
    }

    @Test
    void createBooking_calendarUnavailable_stillReturnsTheBooking() {
        InspectionBookings booking = new InspectionBookings();

        when(inspectorProfileService.getAndUpdateNumber()).thenReturn(7);
        when(inspectorProfileService.getProfile()).thenReturn(new InspectorProfile());
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));
        when(googleCalendarService.syncBooking(booking)).thenThrow(new RuntimeException("Google is down"));

        InspectionBookings result = inspectionBookingsService.createBooking(booking);

        // A calendar outage must not cost the inspector the booking.
        assertThat(result).isEqualTo(booking);
        assertThat(result.getGoogleEventId()).isNull();
    }

    // FIND ALL

    private static BookingRow bookingRow(UUID id, boolean removeTax) {
        return new BookingRow(id, 7, "7 Main St", null, "Toronto", "ON", "M1M 1M1", null, null, null,
                null, null, null, null, "09:30", null, null, removeTax);
    }

    @Test
    void findAll_recentOnly_asksForTheLast90DaysAndCountsTheRest() {
        UUID id = UUID.randomUUID();
        LocalDate from = LocalDate.now().minusDays(InspectionBookingsService.RECENT_DAYS);

        when(inspectionBookingsRepository.findRows(eq(from), any(), eq(true))).thenReturn(List.of(bookingRow(id, false)));
        when(inspectionBookingsRepository.findClientRows(eq(from), any(), eq(true)))
                .thenReturn(List.of(new ClientRow(id, "Ada", "Lovelace", "ada@example.com", null)));
        when(inspectionBookingsRepository.findInvoiceRows(eq(from), any(), eq(true)))
                .thenReturn(List.of(new InvoiceRow(id, "Detached", new BigDecimal("400.00")),
                        new InvoiceRow(id, "Radon Test", new BigDecimal("100.00"))));
        when(inspectionBookingsRepository.countByInspectionDateBefore(from)).thenReturn(3L);

        BookingList result = inspectionBookingsService.findAll(false);

        assertThat(result.olderCount()).isEqualTo(3);
        assertThat(result.bookings()).hasSize(1);
        BookingListItem item = result.bookings().getFirst();
        assertThat(item.id()).isEqualTo(id);
        assertThat(item.inspectionAddress()).isEqualTo("7 Main St");
        assertThat(item.clients()).containsExactly(new BookingListItem.ClientName("Ada", "Lovelace"));
        // Rows written before the status column existed read as Scheduled.
        assertThat(item.status()).isEqualTo(BookingStatus.SCHEDULED);
        assertThat(item.price()).isEqualByComparingTo("565.00");
    }

    @Test
    void findAll_includeOlder_loadsEverythingAndSkipsTheCount() {
        UUID taxFree = UUID.randomUUID();
        UUID unbilled = UUID.randomUUID();

        when(inspectionBookingsRepository.findRows(eq(LocalDate.of(1, 1, 1)), any(), eq(true)))
                .thenReturn(List.of(bookingRow(taxFree, true), bookingRow(unbilled, false)));
        when(inspectionBookingsRepository.findClientRows(any(), any(), eq(true))).thenReturn(List.of());
        when(inspectionBookingsRepository.findInvoiceRows(any(), any(), eq(true)))
                .thenReturn(List.of(new InvoiceRow(taxFree, "Detached", new BigDecimal("500.00"))));

        BookingList result = inspectionBookingsService.findAll(true);

        assertThat(result.olderCount()).isZero();
        assertThat(result.bookings()).extracting(BookingListItem::id).containsExactlyInAnyOrder(taxFree, unbilled);
        assertThat(result.bookings()).filteredOn(b -> b.id().equals(taxFree))
                .singleElement().satisfies(b -> assertThat(b.price()).isEqualByComparingTo("500.00"));
        assertThat(result.bookings()).filteredOn(b -> b.id().equals(unbilled))
                .singleElement().satisfies(b -> assertThat(b.price()).isNull());
        verify(inspectionBookingsRepository, never()).countByInspectionDateBefore(any());
    }

    // FIND BY ID

    @Test
    void findById_bookingExists_returnsBooking() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        InspectionBookings result = inspectionBookingsService.findById(id);

        assertThat(result).isEqualTo(booking);
    }

    @Test
    void findById_bookingNotFound_throwsNoSuchElementException() {
        UUID id = UUID.randomUUID();
        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inspectionBookingsService.findById(id))
                .isInstanceOf(NoSuchElementException.class);
    }

    // GET BOOKING DETAILS

    @Test
    void getBookingDetails_bookingExists_returnsProjection() {
        UUID id = UUID.randomUUID();
        BookingDetails details = mock(BookingDetails.class);

        when(inspectionBookingsRepository.getBookingDetails(id)).thenReturn(details);

        BookingDetails result = inspectionBookingsService.getBookingDetails(id);

        assertThat(result).isEqualTo(details);
    }

    @Test
    void getBookingDetails_bookingNotFound_throwsNoSuchElementException() {
        UUID id = UUID.randomUUID();
        when(inspectionBookingsRepository.getBookingDetails(id)).thenReturn(null);

        assertThatThrownBy(() -> inspectionBookingsService.getBookingDetails(id))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessageContaining(id.toString());
    }

    // GET REPORT FROM BOOKING

    @Test
    void getReportFromBooking_bookingExists_returnsReport() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        InspectionReport report = new InspectionReport();
        booking.setInspectionReport(report);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        InspectionReport result = inspectionBookingsService.getReportFromBooking(id);

        assertThat(result).isEqualTo(report);
    }

    @Test
    void getReportFromBooking_bookingNotFound_throwsRuntimeException() {
        UUID id = UUID.randomUUID();
        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inspectionBookingsService.getReportFromBooking(id))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("booking not found");
    }

    // UPDATE BOOKING

    @Test
    void updateBooking_withInvoices_setsBookingReferenceOnEachInvoice() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        Invoice invoice1 = new Invoice();
        Invoice invoice2 = new Invoice();
        booking.setInvoices(List.of(invoice1, invoice2));

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(new InspectionBookings()));
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);

        ResponseEntity<?> result = inspectionBookingsService.updateBooking(id, booking);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(booking.getId()).isEqualTo(id);
        assertThat(invoice1.getBookings()).isEqualTo(booking);
        assertThat(invoice2.getBookings()).isEqualTo(booking);
        verify(inspectionBookingsRepository).save(booking);
    }

    @Test
    void updateBooking_nullInvoices_savesWithoutError() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setInvoices(null);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(new InspectionBookings()));
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);

        ResponseEntity<?> result = inspectionBookingsService.updateBooking(id, booking);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(booking.getId()).isEqualTo(id);
        verify(inspectionBookingsRepository).save(booking);
    }

    @Test
    void updateBooking_rederivesTheInspectionDateFromTheForm() {
        UUID id = UUID.randomUUID();
        InspectionBookings existing = new InspectionBookings();
        existing.setInspectionDate(LocalDate.of(2026, 3, 14));

        InspectionBookings incoming = new InspectionBookings();
        incoming.setMonth("April");
        incoming.setDay(2);
        incoming.setYear(2026);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(existing));
        when(inspectionBookingsRepository.save(incoming)).thenReturn(incoming);

        inspectionBookingsService.updateBooking(id, incoming);

        assertThat(incoming.getInspectionDate()).isEqualTo(LocalDate.of(2026, 4, 2));
    }

    @Test
    void updateBooking_clearingTheDate_clearsTheInspectionDate() {
        UUID id = UUID.randomUUID();
        InspectionBookings existing = new InspectionBookings();
        existing.setInspectionDate(LocalDate.of(2026, 3, 14));

        InspectionBookings incoming = new InspectionBookings();
        incoming.setInspectionDate(LocalDate.of(2026, 3, 14));

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(existing));
        when(inspectionBookingsRepository.save(incoming)).thenReturn(incoming);

        inspectionBookingsService.updateBooking(id, incoming);

        assertThat(incoming.getInspectionDate()).isNull();
    }

    @Test
    void updateBooking_carriesOverFieldsTheEditFormDoesNotPost() {
        UUID id = UUID.randomUUID();
        InspectionBookings existing = new InspectionBookings();
        existing.setInspectionNumber(1042);
        existing.setGoogleEventId("google-event-1");

        // What the edit form actually posts: no inspection number, no event id.
        InspectionBookings incoming = new InspectionBookings();

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(existing));
        when(inspectionBookingsRepository.save(incoming)).thenReturn(incoming);
        // What a disconnected calendar does: hands the booking's own event id straight back.
        when(googleCalendarService.syncBooking(incoming))
                .thenAnswer(res -> ((InspectionBookings) res.getArgument(0)).getGoogleEventId());

        inspectionBookingsService.updateBooking(id, incoming);

        assertThat(incoming.getInspectionNumber()).isEqualTo(1042);
        assertThat(incoming.getGoogleEventId()).isEqualTo("google-event-1");
    }

    @Test
    void updateBooking_withoutClients_keepsTheStoredOnesInOrder() {
        UUID id = UUID.randomUUID();
        Client ada = new Client(UUID.randomUUID(), "Ada", "Lovelace", null, null, 0, null);
        Client alan = new Client(UUID.randomUUID(), "Alan", "Turing", null, null, 1, null);
        InspectionBookings incoming = new InspectionBookings();

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(new InspectionBookings()));
        when(clientRepository.findByBooking_IdOrderByPosition(id)).thenReturn(List.of(ada, alan));

        inspectionBookingsService.updateBooking(id, incoming);

        assertThat(incoming.getClients())
                .extracting(Client::getId, Client::getPosition, Client::getBooking)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(ada.getId(), 0, incoming),
                        org.assertj.core.groups.Tuple.tuple(alan.getId(), 1, incoming));
    }

    @Test
    void createBooking_numbersClientsInFormOrder() {
        InspectionBookings booking = new InspectionBookings();
        booking.setClients(List.of(new Client(), new Client(), new Client()));
        when(inspectorProfileService.getProfile()).thenReturn(new InspectorProfile());
        when(inspectionBookingsRepository.save(booking)).thenReturn(booking);
        when(inspectionReportsRepository.save(any(InspectionReport.class)))
                .thenAnswer(res -> res.getArgument(0));

        inspectionBookingsService.createBooking(booking);

        assertThat(booking.getClients()).extracting(Client::getPosition).containsExactly(0, 1, 2);
        assertThat(booking.getClients()).allSatisfy(c -> assertThat(c.getBooking()).isSameAs(booking));
    }

    @Test
    void updateBooking_impossibleDate_throwsInsteadOfSaving() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setMonth("April");
        booking.setDay(31);
        booking.setYear(2026);

        assertThatThrownBy(() -> inspectionBookingsService.updateBooking(id, booking))
                .isInstanceOf(IllegalArgumentException.class);

        verify(inspectionBookingsRepository, never()).save(any());
    }

    @Test
    void updateBooking_repositoryThrows_returnsBadRequest() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(new InspectionBookings()));
        when(inspectionBookingsRepository.save(booking)).thenThrow(new RuntimeException("db failure"));

        ResponseEntity<?> result = inspectionBookingsService.updateBooking(id, booking);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // DELETE BOOKING

    @Test
    void deleteBooking_bookingExists_deletesAndReturnsOk() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        ResponseEntity<?> result = inspectionBookingsService.deleteBooking(id);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(inspectionBookingsRepository).delete(booking);
    }

    @Test
    void deleteBooking_takesTheUploadedFilesWithIt() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);
        booking.setInspectionNumber(1330);

        List<String> fileNames = List.of("a.jpg", "b.jpg");
        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));
        when(inspectionImagesRepository.findImageUrlsByBookingId(id)).thenReturn(fileNames);

        inspectionBookingsService.deleteBooking(id);

        verify(inspectionImagesService).deleteBookingFiles(id, 1330, fileNames);
    }

    @Test
    void deleteBooking_readsTheFileNamesBeforeTheRowsAreGone() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        inspectionBookingsService.deleteBooking(id);

        InOrder order = inOrder(inspectionImagesRepository, inspectionBookingsRepository);
        order.verify(inspectionImagesRepository).findImageUrlsByBookingId(id);
        order.verify(inspectionBookingsRepository).delete(booking);
    }

    @Test
    void deleteBooking_removesTheCalendarEventFirst() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);
        booking.setGoogleEventId("google-event-1");

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        inspectionBookingsService.deleteBooking(id);

        verify(googleCalendarService).deleteEvent(booking);
        verify(inspectionBookingsRepository).delete(booking);
    }

    @Test
    void deleteBooking_calendarFailure_stillDeletesTheBooking() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);
        booking.setGoogleEventId("google-event-1");

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));
        doThrow(new RuntimeException("Google is down")).when(googleCalendarService).deleteEvent(booking);

        ResponseEntity<?> result = inspectionBookingsService.deleteBooking(id);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(inspectionBookingsRepository).delete(booking);
    }

    @Test
    void deleteBooking_bookingNotFound_returnsBadRequest() {
        UUID id = UUID.randomUUID();

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.empty());

        ResponseEntity<?> result = inspectionBookingsService.deleteBooking(id);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(inspectionBookingsRepository, never()).delete(any());
    }

    // BOOKING ORDER — what is coming up, then what already happened, then undated

    /** Only the fields the ordering looks at. */
    private BookingListItem booking(String name, String month, Integer day, Integer year) {
        return new BookingListItem(UUID.randomUUID(), null, null, null, null,
                List.of(new BookingListItem.ClientName(null, name)), month, day, year, null, null, null);
    }

    private List<String> orderOf(LocalDate today, BookingListItem... bookings) {
        List<BookingListItem> list = new ArrayList<>(List.of(bookings));
        list.sort(InspectionBookingsService.byInspectionDate(today));
        return list.stream().map(b -> b.clients().getFirst().lastName()).toList();
    }

    @Test
    void order_upcomingBookingsComeFirstAndSoonestLeads() {
        LocalDate today = LocalDate.of(2026, 6, 1);

        List<String> order = orderOf(today,
                booking("later", "August", 20, 2026),
                booking("soonest", "June", 3, 2026),
                booking("middle", "July", 10, 2026));

        assertThat(order).containsExactly("soonest", "middle", "later");
    }

    @Test
    void order_pastBookingsFollowUpcomingWithTheMostRecentFirst() {
        LocalDate today = LocalDate.of(2026, 6, 1);

        List<String> order = orderOf(today,
                booking("longAgo", "January", 5, 2026),
                booking("upcoming", "June", 10, 2026),
                booking("recentPast", "May", 28, 2026));

        assertThat(order).containsExactly("upcoming", "recentPast", "longAgo");
    }

    @Test
    void order_bookingsWithNoDateSitAtTheBottom() {
        LocalDate today = LocalDate.of(2026, 6, 1);

        List<String> order = orderOf(today,
                booking("undated", null, null, null),
                booking("past", "March", 2, 2026),
                booking("upcoming", "June", 30, 2026));

        assertThat(order).containsExactly("upcoming", "past", "undated");
    }

    @Test
    void order_todaysInspectionCountsAsUpcoming() {
        LocalDate today = LocalDate.of(2026, 6, 1);

        List<String> order = orderOf(today,
                booking("yesterday", "May", 31, 2026),
                booking("today", "June", 1, 2026));

        assertThat(order).containsExactly("today", "yesterday");
    }

    @Test
    void order_unparseableDateIsTreatedAsUndatedRatherThanFailing() {
        LocalDate today = LocalDate.of(2026, 6, 1);

        List<String> order = orderOf(today,
                booking("nonsense", "Smarch", 40, 2026),
                booking("real", "June", 5, 2026));

        assertThat(order).containsExactly("real", "nonsense");
    }

    // BOOKING STATUS

    @Test
    void updateStatus_validStatus_savesIt() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        ResponseEntity<?> result = inspectionBookingsService.updateStatus(id, "IN_PROGRESS");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.IN_PROGRESS);
        verify(inspectionBookingsRepository).save(booking);
    }

    @Test
    void updateStatus_unknownStatus_returnsBadRequestWithoutTouchingTheRow() {
        ResponseEntity<?> result = inspectionBookingsService.updateStatus(UUID.randomUUID(), "ON_FIRE");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(inspectionBookingsRepository, never()).save(any());
    }

    @Test
    void updateStatus_bookingNotFound_returnsBadRequest() {
        UUID id = UUID.randomUUID();
        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.empty());

        ResponseEntity<?> result = inspectionBookingsService.updateStatus(id, "COMPLETED");

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(inspectionBookingsRepository, never()).save(any());
    }

    @Test
    void markCompleted_setsCompletedAndSaves() {
        UUID id = UUID.randomUUID();
        InspectionBookings booking = new InspectionBookings();
        booking.setId(id);
        booking.setStatus(BookingStatus.IN_PROGRESS);
        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(booking));

        inspectionBookingsService.markCompleted(id);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.COMPLETED);
        verify(inspectionBookingsRepository).save(booking);
    }

    @Test
    void status_rowsPredatingTheColumn_readBackAsScheduled() {
        InspectionBookings booking = new InspectionBookings();
        booking.setStatus(null);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.SCHEDULED);
    }

    @Test
    void updateBooking_formSave_keepsTheStatusSetFromTheCard() {
        // The booking form has no status control, so its payload arrives with status unset.
        UUID id = UUID.randomUUID();

        InspectionBookings existing = new InspectionBookings();
        existing.setId(id);
        existing.setStatus(BookingStatus.COMPLETED);

        InspectionBookings incoming = new InspectionBookings();
        incoming.setInspectionAddress("1 Status Rd");

        when(inspectionBookingsRepository.findById(id)).thenReturn(Optional.of(existing));

        ResponseEntity<?> result = inspectionBookingsService.updateBooking(id, incoming);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(incoming.getStatus()).isEqualTo(BookingStatus.COMPLETED);
    }
}
