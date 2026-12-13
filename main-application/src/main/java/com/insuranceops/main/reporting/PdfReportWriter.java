package com.insuranceops.main.reporting;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JRParameter;
import net.sf.jasperreports.engine.JasperCompileManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.SimpleJasperReportsContext;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignField;
import net.sf.jasperreports.engine.design.JRDesignParameter;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignStaticText;
import net.sf.jasperreports.engine.design.JRDesignTextElement;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.HorizontalTextAlignEnum;
import net.sf.jasperreports.engine.type.ModeEnum;
import net.sf.jasperreports.engine.type.OrientationEnum;
import net.sf.jasperreports.engine.type.TextAdjustEnum;
import net.sf.jasperreports.engine.type.VerticalTextAlignEnum;
import net.sf.jasperreports.engine.type.WhenNoDataTypeEnum;
import net.sf.jasperreports.export.SimpleExporterInput;
import net.sf.jasperreports.export.SimpleOutputStreamExporterOutput;
import net.sf.jasperreports.pdf.JRPdfExporter;
import net.sf.jasperreports.pdf.SimplePdfExporterConfiguration;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.insuranceops.main.reporting.ReportTable.Column;
import static com.insuranceops.main.reporting.ReportTable.Kind;

@Component
@Profile("oracle")
class PdfReportWriter {
    private static final int PAGE_WIDTH = 842;
    private static final int MARGIN = 36;
    private static final int BODY_WIDTH = PAGE_WIDTH - 2 * MARGIN;
    private static final Color NAVY = new Color(22, 46, 65);
    private static final Color SLATE = new Color(62, 79, 94);
    private static final Color RULE = new Color(212, 222, 228);
    private static final String FONT = "DejaVu Sans";
    private final Map<List<Column>, JasperReport> layouts = new ConcurrentHashMap<>();

    byte[] write(ReportFilter filter, List<ReportTable> tables) throws JRException {
        var prints = new ArrayList<JasperPrint>();
        for (var table : tables) {
            var note = table.rows().isEmpty() ? "No matching records." : "";
            if (table.title().equals("Monthly summary")) {
                note = "Stored batch summaries for complete months. " + note;
            }
            var parameters = new HashMap<String, Object>();
            parameters.put("SectionTitle", table.title());
            parameters.put("Scope", filter.scope());
            parameters.put("Note", note);
            parameters.put(JRParameter.REPORT_LOCALE, Locale.US);
            var layout = layouts.computeIfAbsent(table.columns(), PdfReportWriter::compile);
            prints.add(JasperFillManager.fillReport(layout, parameters, new JRMapCollectionDataSource(rows(table))));
        }
        var output = new ByteArrayOutputStream();
        var exporter = new JRPdfExporter();
        var configuration = new SimplePdfExporterConfiguration();
        configuration.setMetadataTitle("Insurance operations | " + filter.scope());
        exporter.setConfiguration(configuration);
        exporter.setExporterInput(SimpleExporterInput.getInstance(prints));
        exporter.setExporterOutput(new SimpleOutputStreamExporterOutput(output));
        exporter.exportReport();
        return output.toByteArray();
    }

    private static List<Map<String, ?>> rows(ReportTable table) {
        var rows = new ArrayList<Map<String, ?>>(table.rows().size());
        for (var values : table.rows()) {
            var row = new HashMap<String, String>();
            for (int i = 0; i < values.size(); i++) {
                Object value = values.get(i);
                if (value != null) {
                    var display = switch (table.columns().get(i).kind()) {
                        case MONEY -> String.format(Locale.US, "%,.2f", value);
                        case COUNT -> String.format(Locale.US, "%,d", value);
                        default -> value.toString();
                    };
                    row.put("column" + i, display);
                }
            }
            rows.add(row);
        }
        return rows;
    }

    private static JasperReport compile(List<Column> columns) {
        try {
            var context = new SimpleJasperReportsContext();
            context.setProperty("net.sf.jasperreports.compiler.java", "net.sf.jasperreports.jdt.JRJdtCompiler");
            return JasperCompileManager.getInstance(context).compile(design(columns));
        } catch (JRException error) {
            throw new IllegalStateException("Could not compile the insurance report layout", error);
        }
    }

    private static JasperDesign design(List<Column> columns) throws JRException {
        var design = new JasperDesign();
        design.setName("insurance_operations");
        design.setPageWidth(PAGE_WIDTH);
        design.setPageHeight(595);
        design.setOrientation(OrientationEnum.LANDSCAPE);
        design.setLeftMargin(MARGIN);
        design.setRightMargin(MARGIN);
        design.setTopMargin(32);
        design.setBottomMargin(28);
        design.setColumnWidth(BODY_WIDTH);
        design.setWhenNoDataType(WhenNoDataTypeEnum.ALL_SECTIONS_NO_DETAIL);
        for (String name : List.of("SectionTitle", "Scope", "Note")) {
            var parameter = new JRDesignParameter();
            parameter.setName(name);
            parameter.setValueClass(String.class);
            design.addParameter(parameter);
        }

        var title = band(91);
        title.addElement(label("Insurance operations", 0, 0, BODY_WIDTH, 16, 10, NAVY, true));
        title.addElement(field("$P{SectionTitle}", 0, 17, BODY_WIDTH, 28, 22, NAVY, true));
        title.addElement(field("$P{Scope}", 0, 50, BODY_WIDTH, 15, 10, SLATE, false));
        title.addElement(field("$P{Note}", 0, 67, BODY_WIDTH, 14, 9, SLATE, false));
        design.setPageHeader(title);

        var header = band(31);
        var detail = band(23);
        int x = 0;
        for (int i = 0; i < columns.size(); i++) {
            var column = columns.get(i);
            var aligned = column.kind() == Kind.COUNT || column.kind() == Kind.MONEY
                    ? HorizontalTextAlignEnum.RIGHT : HorizontalTextAlignEnum.LEFT;
            var name = "column" + i;
            var dataField = new JRDesignField();
            dataField.setName(name);
            dataField.setValueClass(String.class);
            design.addField(dataField);
            var caption = label(column.header(), x, 0, column.width(), 31, 9, Color.WHITE, true);
            caption.setHorizontalTextAlign(aligned);
            caption.setBackcolor(NAVY);
            caption.setMode(ModeEnum.OPAQUE);
            header.addElement(caption);
            var value = field("$F{" + name + "}", x, 0, column.width(), 23, 9, NAVY, false);
            value.setHorizontalTextAlign(aligned);
            value.setBlankWhenNull(true);
            value.setTextAdjust(TextAdjustEnum.STRETCH_HEIGHT);
            value.getLineBox().getBottomPen().setLineWidth(0.5f);
            value.getLineBox().getBottomPen().setLineColor(RULE);
            detail.addElement(value);
            x += column.width();
        }
        design.setColumnHeader(header);
        ((JRDesignSection) design.getDetailSection()).addBand(detail);

        var footer = band(21);
        var page = field("\"Section page \" + $V{PAGE_NUMBER}", 0, 0, BODY_WIDTH, 20, 9, SLATE, false);
        page.setHorizontalTextAlign(HorizontalTextAlignEnum.RIGHT);
        footer.addElement(page);
        design.setPageFooter(footer);
        return design;
    }

    private static JRDesignBand band(int height) {
        var band = new JRDesignBand();
        band.setHeight(height);
        return band;
    }

    private static JRDesignStaticText label(String text, int x, int y, int width, int height,
                                            float size, Color color, boolean bold) {
        var element = new JRDesignStaticText();
        element.setText(text);
        style(element, x, y, width, height, size, color, bold);
        return element;
    }

    private static JRDesignTextField field(String expression, int x, int y, int width, int height,
                                           float size, Color color, boolean bold) {
        var element = new JRDesignTextField();
        element.setExpression(new JRDesignExpression(expression));
        style(element, x, y, width, height, size, color, bold);
        return element;
    }

    private static void style(JRDesignTextElement element, int x, int y, int width, int height,
                              float size, Color color, boolean bold) {
        element.setX(x);
        element.setY(y);
        element.setWidth(width);
        element.setHeight(height);
        element.setFontName(FONT);
        element.setFontSize(size);
        element.setForecolor(color);
        element.setBold(bold);
        element.setVerticalTextAlign(VerticalTextAlignEnum.MIDDLE);
        element.getLineBox().setLeftPadding(5);
        element.getLineBox().setRightPadding(5);
    }
}
