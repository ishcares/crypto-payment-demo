package com.ishita.payment.reconciliation.explain;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.ishita.payment.reconciliation.Finding;

/**
 * Adds a plain-English explanation to each finding: the local AI's if it is switched on and
 * answers well, otherwise the code-written template. Every finding always gets one.
 */
@Service
public class FindingExplanationService {

    private final OllamaExplainer ai;
    private final TemplateExplainer template;
    private final OllamaProperties properties;

    public FindingExplanationService(OllamaExplainer ai, TemplateExplainer template, OllamaProperties properties) {
        this.ai = ai;
        this.template = template;
        this.properties = properties;
    }

    public List<Finding> explainAll(List<Finding> findings) {
        List<Finding> explained = new ArrayList<>(findings.size());
        for (int i = 0; i < findings.size(); i++) {
            Finding finding = findings.get(i);
            // Findings are sorted most serious first, so the AI's limited budget goes to those.
            boolean tryAi = ai.isEnabled() && i < properties.maxFindings();
            Explanation explanation = (tryAi ? ai.explain(finding) : Optional.<Explanation>empty())
                    .or(() -> template.explain(finding))
                    .orElseThrow();
            explained.add(finding.withExplanation(explanation));
        }
        return explained;
    }
}
