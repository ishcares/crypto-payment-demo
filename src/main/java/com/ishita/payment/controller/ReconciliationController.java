package com.ishita.payment.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ishita.payment.reconciliation.ReconciliationReport;
import com.ishita.payment.reconciliation.ReconciliationService;
import com.ishita.payment.reconciliation.explain.FindingExplanationService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Store-owner view: where do our records and BTCPay's disagree?
 *
 * A GET, because it only reads: running it any number of times changes nothing.
 * NOTE: like the rest of this demo API it has no login yet. Before running it anywhere public,
 * this endpoint must be limited to the store owner, because it lists orders and refunds.
 */
@RestController
@RequestMapping("/api/reconciliation")
@Tag(name = "Reconciliation", description = "Compare our records with BTCPay's (read-only)")
public class ReconciliationController {

    private final ReconciliationService reconciliationService;
    private final FindingExplanationService explanationService;

    public ReconciliationController(ReconciliationService reconciliationService,
                                    FindingExplanationService explanationService) {
        this.reconciliationService = reconciliationService;
        this.explanationService = explanationService;
    }

    @GetMapping("/report")
    @Operation(summary = "Run the reconciliation checks",
            description = "Lists missed payments, PAID orders BTCPay can't back up, refunds open too long and abandoned orders. "
                    + "Changes nothing. 'notChecked' lists anything BTCPay couldn't answer for.")
    @ApiResponse(responseCode = "200", description = "Report (an empty findings list is only all-clear if notChecked is empty too)")
    @ApiResponse(responseCode = "503", description = "BTCPay is not configured on this server")
    public ReconciliationReport report(
            @Parameter(description = "Add a plain-English explanation to each finding (local AI if switched on, else templates)")
            @RequestParam(defaultValue = "true") boolean explain) {
        ReconciliationReport report = reconciliationService.run();
        return explain ? report.withFindings(explanationService.explainAll(report.findings())) : report;
    }
}
