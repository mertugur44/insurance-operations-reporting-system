package com.insuranceops.main.reporting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;

import net.sf.jasperreports.engine.JRException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("oracle")
@RequestMapping("/api/reports")
class ReportController {
    enum Detail { SUMMARY, DETAILED }

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final OperationsReportService reports;
    private final ExcelReportWriter excel;
    private final PdfReportWriter pdf;
    private final Semaphore exportSlots = new Semaphore(2);

    ReportController(OperationsReportService reports, ExcelReportWriter excel, PdfReportWriter pdf) {
        this.reports = reports;
        this.excel = excel;
        this.pdf = pdf;
    }

    @GetMapping("/operations.xlsx")
    ResponseEntity<byte[]> excel(@RequestParam String from, @RequestParam String to,
                                 @RequestParam(required = false) ReportFilter.Product product,
                                 @RequestParam(defaultValue = "DETAILED") Detail detail) throws IOException {
        var filter = ReportFilter.parse(from, to, product);
        acquireExportSlot();
        try {
            return download(filter, detail, XLSX, "xlsx", excel.write(filter, tables(filter, detail)));
        } finally {
            exportSlots.release();
        }
    }

    @GetMapping("/operations.pdf")
    ResponseEntity<byte[]> pdf(@RequestParam String from, @RequestParam String to,
                               @RequestParam(required = false) ReportFilter.Product product,
                               @RequestParam(defaultValue = "DETAILED") Detail detail) throws JRException {
        var filter = ReportFilter.parse(from, to, product);
        acquireExportSlot();
        try {
            return download(filter, detail, MediaType.APPLICATION_PDF, "pdf", pdf.write(filter, tables(filter, detail)));
        } finally {
            exportSlots.release();
        }
    }

    private void acquireExportSlot() {
        if (!exportSlots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Reports are busy. Try again shortly.");
        }
    }

    private List<ReportTable> tables(ReportFilter filter, Detail detail) {
        return reports.load(filter, detail == Detail.DETAILED);
    }

    private static ResponseEntity<byte[]> download(ReportFilter filter, Detail detail, MediaType type,
                                                   String extension, byte[] data) {
        String product = filter.product() == null ? "" : filter.product() == ReportFilter.Product.VEHICLE ? "-araç" : "-konut";
        String scope = detail == Detail.SUMMARY ? "özet" : "ayrıntılı";
        String fileName = "MU-Sigorta-" + scope + "-" + filter.from() + "_" + filter.to() + product + "." + extension;
        return ResponseEntity.ok().contentType(type).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .body(data);
    }
}
