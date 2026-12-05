package ca.inspection.home.inspection.service;

import ca.inspection.home.inspection.DTO.ActionList;
import ca.inspection.home.inspection.DTO.FieldGroup;
import ca.inspection.home.inspection.DTO.ImageLocation;
import ca.inspection.home.inspection.DTO.NavSection;
import ca.inspection.home.inspection.DTO.ReportDiagram;
import ca.inspection.home.inspection.entity.*;
import ca.inspection.home.inspection.repository.ImageAnnotationRepository;
import ca.inspection.home.inspection.repository.InspectionBookingsRepository;
import ca.inspection.home.inspection.repository.InspectionImagesRepository;
import ca.inspection.home.inspection.repository.InspectionRecommendationFieldRepository;
import ca.inspection.home.inspection.repository.InspectionFieldDefinitionValueRepository;
import ca.inspection.home.inspection.repository.InspectionReportsRepository;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class ReportViewService {

    private static final Map<String, String> navSectionColours = new LinkedHashMap<>() {{
        put("summary",     "#943b08");
        put("roofing",     "#a68368");
        put("exterior",    "#7BB369");
        put("structure",   "#777777");
        put("electrical",  "#FFA500");
        put("heating",     "#ff6d4d");
        put("cooling",     "#399cff");
        put("insulation",  "#ffb6c1");
        put("plumbing",    "#ADD8E6");
        put("interior",    "#D2D1CD");
        put("appendix",    "#5c5a52");
    }};

    @Autowired
    private SpringTemplateEngine templateEngine;

    @Autowired
    private RestTemplate restTemplate;

    @Autowired
    private InspectionImagesService inspectionImagesService;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${pdf.service.url}")
    private String pdfServiceUrl;

    @Autowired
    private InspectionImagesRepository inspectionImagesRepository;

    @Autowired
    private InspectionBookingsRepository inspectionBookingsRepository;

    @Autowired
    private InspectionReportsRepository inspectionReportsRepository;

    @Autowired
    private ImageAnnotationRepository imageAnnotationRepository;

    @Autowired
    private CompanyAssetService companyAssetService;

    @Autowired
    private RecommendationDiagramService recommendationDiagramService;

    @Autowired
    private InspectionFieldDefinitionValueRepository inspectionFieldDefinitionValueRepository;

    public record ReportData(InspectionBookings booking, InspectionReport report) {}

    // Everything the report reads from the database, in one short transaction. Encoding the
    // photos and rendering the PDF come after it, so neither holds a connection.
    @Transactional(readOnly = true)
    public ReportData loadReportData(UUID bookingId){
        InspectionBookings booking = inspectionBookingsRepository.findById(bookingId).orElseThrow();
        Hibernate.initialize(booking.getClients());
        Hibernate.initialize(booking.getInvoices());

        InspectionReport report = inspectionReportsRepository.findByInspectionBooking_Id(bookingId);
        getOtherFields(report);
        return new ReportData(booking, report);
    }

    public void getOtherFields(InspectionReport report){
        List<UUID> fieldIds = report.getFields().stream().map(InspectionField::getId).toList();
        if (fieldIds.isEmpty()) return;

        //Field images
        Map<UUID, List<InspectionImage>> imagesMap = inspectionImagesRepository
                .findByInspectionField_IdIn(fieldIds).stream()
                .collect(Collectors.groupingBy(img -> img.getInspectionField().getId()));

        //Image Ids
        List<UUID> imageIds = imagesMap.values().stream()
                .flatMap(List::stream).map(InspectionImage::getId).toList();

        //Annotations
        Map<UUID, Set<ImageAnnotation>> annotationMap;
        if (imageIds.isEmpty()){
            annotationMap = Map.of();
        } else {
            annotationMap = imageAnnotationRepository.findByInspectionImageIdIn(imageIds).stream()
                    .collect(Collectors.groupingBy(ann -> ann.getInspectionImage().getId(),
                            Collectors.toSet()));
        }

        //Put into report
        report.getFields().forEach(field -> {
            List<InspectionImage> images = imagesMap.getOrDefault(field.getId(), new ArrayList<>());
            images.forEach(img ->
                    img.setReportAnnotations(annotationMap.getOrDefault(img.getId(), Set.of())));
            field.setInspectionImages(images);
        });

        getRecommendationDiagrams(report);
    }

    public void getRecommendationDiagrams(InspectionReport report){
        Set<UUID> valueIds = report.getFields().stream()
                .map(InspectionField::getSelectedValue)
                .filter(Objects::nonNull)
                .map(InspectionFieldDefinitionValue::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (valueIds.isEmpty()) return;

        // Encoded once per distinct file, however many recommendations use it.
        Map<String, String> base64ByFile = new HashMap<>();
        Map<UUID, List<ReportDiagram>> diagramsByValue = new HashMap<>();

        inspectionFieldDefinitionValueRepository.findAllWithDiagrams(valueIds).forEach(value -> {
            List<ReportDiagram> diagrams = value.getDiagrams().stream()
                    .map(diagram -> {
                        String base64 = base64ByFile.computeIfAbsent(diagram.getFileName(),
                                file -> recommendationDiagramService.toBase64(diagram));
                        return base64 == null ? null : new ReportDiagram(diagram.getTitle(), base64, null);
                    })
                    .filter(Objects::nonNull)
                    .toList();

            if (!diagrams.isEmpty()) diagramsByValue.put(value.getId(), diagrams);
        });

        report.getFields().forEach(field -> {
            InspectionFieldDefinitionValue value = field.getSelectedValue();
            List<ReportDiagram> diagrams = value == null
                    ? null : diagramsByValue.get(value.getId());
            if (diagrams == null) return;

            field.setRecommendationDiagrams(diagrams.stream()
                    .map(d -> new ReportDiagram(d.getTitle(), d.getBase64(), null))
                    .collect(Collectors.toList()));
        });
    }

    public Comparator<InspectionField> getComparator(){
        // Place, then type, then the order the inspector set on the report layout page.
        Comparator<InspectionField> fieldComparator = Comparator.comparingInt(
                f -> ReportSectionOrder.placeIndex(f.getInspectionFieldDefinition().getFieldPlace()));

        fieldComparator = fieldComparator.thenComparingInt(
                f -> ReportSectionOrder.typeIndex(f.getInspectionFieldDefinition().getFieldType()));

        fieldComparator = fieldComparator.thenComparingInt(f -> {
            Integer order = f.getInspectionFieldDefinition().getReportOrder();
            return order == null ? Integer.MAX_VALUE : order;
        });

        fieldComparator = fieldComparator.thenComparing(
                f -> f.getInspectionFieldDefinition().getFieldName(),
                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));

        return fieldComparator;
    }

    // The report already carries its booking (it is fetch joined), so the inspection number
    // is read once here rather than re-queried per image.
    private Integer inspectionNumberOf(InspectionReport report){
        InspectionBookings booking = report == null ? null : report.getInspectionBooking();
        return booking == null ? null : booking.getInspectionNumber();
    }

    public List<InspectionField> getSortedFields(InspectionReport report){
        Comparator<InspectionField> fieldComparator = getComparator();
        List<InspectionField> fields = report.getFields().stream()
                .filter(f -> f != null)
                .filter(f -> f.getInspectionFieldDefinition() != null)
                .filter(f -> f.getInspectionFieldDefinition().getFieldPlace() != null)
                .filter(f -> f.getInspectionFieldDefinition().getFieldType() != null)
                .sorted(fieldComparator)
                .toList();

        Integer inspectionNumber = inspectionNumberOf(report);
        fields.forEach(field -> {
            if (field.getInspectionImages() != null && !field.getInspectionImages().isEmpty()){
                field.getInspectionImages().forEach(image -> {
                    ImageLocation location =
                            ImageLocation.of(inspectionNumber, image.getImageUrl());
                    String src = inspectionImagesService.toBase64(location, image.getReportAnnotations());
                    image.setBase64(src);
                });

                // A photo that would not encode is dropped
                List<InspectionImage> usable = field.getInspectionImages().stream()
                        .filter(image -> image.getBase64() != null)
                        .collect(Collectors.toList());
                if (usable.size() != field.getInspectionImages().size()){
                    log.warn("Report {} is missing {} unreadable photo(s) on field {}",
                            report.getId(),
                            field.getInspectionImages().size() - usable.size(),
                            field.getId());
                }
                field.setInspectionImages(usable);
            }
        });

        return fields;
    }

    public Map<String, Map<String, List<FieldGroup>>> getAllFields(List<InspectionField> fields){
        Map<String, Map<String, List<FieldGroup>>> byPlace = new LinkedHashMap<>();

        for (InspectionField field : fields){
            InspectionFieldDefinition definition = field.getInspectionFieldDefinition();

            List<FieldGroup> groups = byPlace
                    .computeIfAbsent(definition.getFieldPlace(), place -> new LinkedHashMap<>())
                    .computeIfAbsent(definition.getFieldType(), type -> new ArrayList<>());

            FieldGroup group = groups.stream()
                    .filter(existing -> existing.matches(definition))
                    .findFirst()
                    .orElse(null);

            if (group == null){
                group = new FieldGroup(definition, new ArrayList<>());
                groups.add(group);
            }
            group.fields().add(field);
        }

        return byPlace;
    }

    public void numberFigures(Map<String, Map<String, List<FieldGroup>>> allFields){
        int figure = 0;

        for (Map<String, List<FieldGroup>> byType : allFields.values()){
            for (List<FieldGroup> groups : byType.values()){
                for (FieldGroup group : groups){
                    for (InspectionField field : group.fields()){
                        // Diagrams first: they print above the photos.
                        if (field.getRecommendationDiagrams() != null){
                            for (ReportDiagram diagram : field.getRecommendationDiagrams()){
                                diagram.setFigureNumber(++figure);
                            }
                        }

                        if (field.getInspectionImages() == null) continue;
                        for (InspectionImage image : field.getInspectionImages()){
                            image.setFigureNumber(++figure);
                        }
                    }
                }
            }
        }
    }

    public Map<String, List<InspectionField>> getSummaryFields(List<InspectionField> fields){
        return fields.stream()
                .filter(f -> Boolean.TRUE.equals(f.getIncludeInSummary()))
                .filter(f -> f.getInspectionFieldDefinition().getFieldType().equals("recommendations"))
                .filter(f -> f.getInspectionRecommendationField() != null)
                .collect(Collectors.groupingBy(
                        f -> f.getInspectionFieldDefinition().getFieldPlace(),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));

    }

    // Every recommendation, not just the ones ticked for the summary, so the cost total is complete.
    public ActionList getActionList(List<InspectionField> sortedFields, boolean pricedOnly){
        return ActionList.of(sortedFields, pricedOnly);
    }

    public void setCoverPageImageBase64(InspectionReport report){
        InspectionImage coverImage = report.getCoverPageImage();
        if (coverImage != null){
            ImageLocation location = ImageLocation.of(
                    inspectionNumberOf(report), coverImage.getImageUrl());
            String base64 = inspectionImagesService.toBase64(location, null);
            coverImage.setBase64(base64);
        }
    }

    public List<String> getCompanyAssetsBase64(){
        return companyAssetService.getAllAssets().stream()
                .map(asset -> companyAssetService.toBase64(asset))
                .collect(Collectors.toList());
    }

    // Nav section colours

    public List<NavSection> getPopulatedNavSections(
            // Only the place keys matter here, so the shape of the values is left open.
            Map<String, ?> allFields,
            Map<String, List<InspectionField>> summaryFields,
            boolean hasAppendix
    ){
        List<NavSection> sections = new ArrayList<>();

        if (summaryFields != null && !summaryFields.isEmpty()){
            sections.add(new NavSection("summary", "Summary", "summary-page", navSectionColours.get("summary")));
        }

        navSectionColours.forEach((key, colour) -> {
            if (allFields.containsKey(key)) {
                sections.add(new NavSection(key, HelperFunctions.capitalizeFirstLetter(key), "place-" + key, colour));
            }
        });

        if (hasAppendix){
            sections.add(new NavSection("appendix", "Appendix", "appendix-page", navSectionColours.get("appendix")));
        }

        return sections;
    }

    public String buildColourVariablesCSS() {
        StringBuilder sb = new StringBuilder(":root {\n");
        navSectionColours.forEach((key, colour) -> {
            sb.append("\t--place-").append(key).append(": ").append(colour).append(";\n");
        });
        sb.append("}\n");
        return sb.toString();
    }

    public String buildNavPageCSS(){
        StringBuilder sb = new StringBuilder();
        navSectionColours.keySet().forEach(key -> {
            sb.append("@page ").append(key).append("-page { ") //page stuff
                    .append("size: Letter portrait;\n")
                    .append("margin: 36mm 15mm 20mm 15mm;\n")
                    .append("@top-left { content: element(nav-").append(key).append("); width: 100% }")
                    .append("@top-right { content: none;} ")
                    .append("@bottom-center { content: element(running-footer); }")
                    .append("}\n");
            sb.append(".report-header-block-").append(key) // css on page
                    .append(" { position: running(nav-").append(key).append(");")
                    .append("border-bottom: 1px solid var(--border);\n")
                    .append("width: 100%; }\n");
        });
        return sb.toString();
    }

    // PDF generation

    static final int KEPT_RENDERS = 3;

    private record RenderedPdf(String inputHash, byte[] pdf) {}

    // The last few rendered reports by booking, so emailing right after a preview does not
    // render again. One is reused only while the HTML and appendix it came from are unchanged.
    private final Map<UUID, RenderedPdf> renderedPdfs = Collections.synchronizedMap(
            new LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, RenderedPdf> eldest) {
                    return size() > KEPT_RENDERS;
                }
            });

    private static String hashOf(String html, byte[] appendixBytes){
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(html.getBytes(StandardCharsets.UTF_8));
            if (appendixBytes != null) digest.update(appendixBytes);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public byte[] generatePdf(String templateName, Context context, UUID bookingId, byte[] appendixBytes){
        // try-with-resources: an unclosed stream keeps a handle on the file, which on Windows
        // blocks the next build from overwriting target/classes/static/styles.css.
        try (InputStream stylesheet = getClass().getClassLoader().getResourceAsStream("static/styles.css")) {
            if (stylesheet == null) throw new IOException("static/styles.css not found on the classpath");

            String css = new String(stylesheet.readAllBytes(), StandardCharsets.UTF_8);
            css += "\n" + buildColourVariablesCSS();
            css += "\n" + buildNavPageCSS();
            context.setVariable("css", css);
        } catch (Exception e) {
            throw new RuntimeException("Could not load styles.css", e);
        }

        String html = templateEngine.process(templateName, context);

        String inputHash = hashOf(html, appendixBytes);
        RenderedPdf earlier = renderedPdfs.get(bookingId);
        if (earlier != null && earlier.inputHash().equals(inputHash)){
            log.debug("Report for booking {} is unchanged; reusing its last render", bookingId);
            return earlier.pdf();
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> body = new HashMap<>();
        body.put("html", html);
        body.put("bookingId", bookingId);

        if (appendixBytes != null){
            body.put("appendixBase64", Base64.getEncoder().encodeToString(appendixBytes));
        }

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

        ResponseEntity<byte[]> response = restTemplate.exchange(
                pdfServiceUrl + "/generate-pdf",
                HttpMethod.POST,
                request,
                byte[].class
        );

        byte[] pdf = response.getBody();
        if (pdf != null) renderedPdfs.put(bookingId, new RenderedPdf(inputHash, pdf));
        return pdf;
    }
}
