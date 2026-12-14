package com.insuranceops.main.analysis;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisModel.*;
import static com.insuranceops.main.analysis.AnalysisOutput.*;

@Service
@Profile("oracle")
final class AnalysisOrchestrator {
    private final AnalysisModel model;
    private final OperationsAnalysisAgent analysis;
    private final ReportingAgent reporting;

    AnalysisOrchestrator(AnalysisModel model, OperationsAnalysisAgent analysis, ReportingAgent reporting) {
        this.model = model;
        this.analysis = analysis;
        this.reporting = reporting;
    }

    boolean available() {
        return model.available().isPresent();
    }

    Result run(Request request, Consumer<Step> progress) {
        var available = model.available();
        if (available.isEmpty()) return Result.status(Status.UNAVAILABLE, null);
        if (request.from() == null || request.to() == null || request.from().isAfter(request.to()) ||
                request.from().getYear() < 1 || request.to().getYear() > 9998 ||
                ChronoUnit.DAYS.between(request.from(), request.to()) > 365) {
            return Result.status(Status.INVALID_REQUEST, null);
        }
        var scope = new Scope(request.from(), request.to(), request.product(), LocalDate.now(ZoneId.of("Europe/Istanbul")));
        String concepts = AnalysisQuestion.concepts(request.question());
        if (concepts.isEmpty()) return Result.status(Status.UNSUPPORTED, scope);
        var session = new Session(available.get(), progress);
        try {
            progress.accept(new Step(Stage.ANALYSIS_STARTED, null));
            var preset = AnalysisQuestion.preset(request.question());
            boolean requiresComparison = AnalysisQuestion.requiresPortfolioComparison(request.question(), concepts, preset);
            if (preset == null) preset = AnalysisQuestion.singleTool(concepts, requiresComparison);
            var findings = analysis.analyze(session, concepts, scope, preset, requiresComparison, progress);
            if (findings.status() != Status.COMPLETED) return Result.status(findings.status(), scope);
            progress.accept(new Step(Stage.ANALYSIS_VALIDATED, null));
            progress.accept(new Step(Stage.REPORTING_STARTED, null));
            var report = reporting.report(session, concepts, scope, findings.observations(), findings.requiredFinding(),
                    findings.portfolioMetrics());
            progress.accept(new Step(Stage.REPORTING_COMPLETED, null));
            return report;
        } catch (InvalidOutput invalid) {
            session.logRejection(invalid);
            return Result.status(Status.INVALID_RESPONSE, scope);
        } catch (ProviderFailure failure) {
            return Result.status(Status.PROVIDER_FAILURE, scope);
        } catch (DataFailure failure) {
            return Result.status(Status.DATA_FAILURE, scope);
        }
    }

    record Request(String question, LocalDate from, LocalDate to, Product product) {}
}
