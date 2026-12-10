package com.ishita.payment.reconciliation.explain;

/**
 * A plain-English explanation of one finding, for the store owner.
 *
 * Display only: nothing in the app ever decides anything based on this text. The finding's
 * type, summary and facts (written by code) are what count.
 *
 * @param text      what the finding means
 * @param nextStep  what a person could check or do next
 * @param writtenBy who wrote it: "template" (code) or "ai:ollama/<model>", so the reader always
 *                  knows when they are reading AI text
 */
public record Explanation(String text, String nextStep, String writtenBy) {
}
