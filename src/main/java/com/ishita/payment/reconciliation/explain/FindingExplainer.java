package com.ishita.payment.reconciliation.explain;

import java.util.Optional;

import com.ishita.payment.reconciliation.Finding;

/**
 * Something that can explain a finding in plain English: code templates, a local AI, or (later)
 * a hosted AI. They are interchangeable; the money checks never depend on which one is used.
 */
public interface FindingExplainer {

    /** Empty if this explainer can't explain right now (AI switched off, down, or gave a bad answer). */
    Optional<Explanation> explain(Finding finding);
}
