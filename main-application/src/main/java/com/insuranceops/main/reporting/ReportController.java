package com.insuranceops.main.reporting;

import java.io.IOException;

import net.sf.jasperreports.engine.JRException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("oracle")
@RequestMapping("/api/reports")
class ReportController {
    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final OperationsReportService reports;
    private final ExcelReportWriter excel;
    private final PdfReportWriter pdf;

    ReportController(OperationsReportService reports, ExcelReportWriter excel, PdfReportWriter pdf) {
        this.reports = reports;
        this.excel = excel;
        this.pdf = pdf;
    }

    @GetMapping("/operations.xlsx")
    ResponseEntity<byte[]> excel(@RequestParam String from, @RequestParam String to,
                                 @RequestParam(required = false) ReportFilter.Product product) throws IOException {
        var filter = ReportFilter.parse(from, to, product);
        return download(filter, XLSX, "xlsx", excel.write(filter, reports.load(filter)));
    }

    @GetMapping("/operations.pdf")
    ResponseEntity<byte[]> pdf(@RequestParam String from, @RequestParam String to,
                               @RequestParam(required = false) ReportFilter.Product product) throws JRException {
        var filter = ReportFilter.parse(from, to, product);
        return download(filter, MediaType.APPLICATION_PDF, "pdf", pdf.write(filter, reports.load(filter)));
    }

    private static ResponseEntity<byte[]> download(ReportFilter filter, MediaType type, String extension, byte[] data) {
        String product = filter.product() == null ? "" : "-" + filter.product().name();
        String fileName = "insurance-operations-" + filter.from() + "-to-" + filter.to() + product + "." + extension;
        return ResponseEntity.ok().contentType(type).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
                .body(data);
    }
}
