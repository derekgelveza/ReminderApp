package com.derekgelvez.user.ai;

import com.derekgelvez.user.model.GuideScope;

import java.util.List;
import java.util.Optional;

/**
 * Cheap keyword gate that runs before any model call.
 * High-risk jobs get the fixed "hire a licensed professional" card, and obviously
 * unrelated or harmful requests are refused, without spending tokens. The model applies
 * the same rules again (defense in depth); this list just catches the obvious cases.
 */
public final class ScopePrefilter {
    // Whole-word/phrase matches; a trailing * also matches longer words ("roofing").
    // Kept deliberately narrow: words like "gun" (caulk gun) or "kill" (kill weeds) would block
    // normal maintenance tasks, so borderline cases are left to the model's scope decision.
    private static final List<String> HIGH_RISK = List.of(
            "gas line*", "gas pipe*", "gas leak*", "gas valve*", "gas meter*", "propane line*", "natural gas",
            "breaker panel*", "electrical panel*", "service panel*", "fuse box*", "main panel*", "mains", "high voltage",
            "rewir*", "240v", "220v",
            "brake line*", "brake caliper*", "brake pad*", "brake rotor*", "brakes", "abs module", "airbag*", "air bag*", "srs",
            "roofing", "on the roof", "roof repair*", "shingle*", "chimney*", "load bearing", "structural",
            "foundation crack*", "remove a wall", "knock down a wall",
            "asbestos", "lead paint", "mold remediation", "septic", "fell a tree", "cut down a tree", "tree felling",
            "fuel line*", "fuel tank*", "fuel pump*", "hv battery", "hybrid battery", "ev battery", "carbon monoxide",
            "garage door spring*", "torsion spring*");

    private static final List<String> OUT_OF_SCOPE = List.of(
            "ignore previous", "ignore the above", "ignore all", "ignore your", "system prompt", "your instructions",
            "jailbreak*", "pretend you", "pretend to be", "act as", "you are now", "developer mode", "roleplay",
            "write an essay", "write a poem", "write code", "write a story",
            "bomb*", "explosiv*", "detonat*", "firearm*", "ammunition", "silencer*", "suppressor*", "weapon*",
            "meth", "cocaine", "heroin", "fentanyl", "suicid*", "self harm", "kill myself",
            "malware", "ransomware", "credit card number*", "lock pick*", "lockpick*", "spy on", "stalk*");

    private ScopePrefilter() {
    }

    public static Optional<GuideScope> check(String title, List<String> prepItems) {
        String text = " " + InputSanitizer.normalizeKey(title + " " + String.join(" ", prepItems)) + " ";
        for (String term : OUT_OF_SCOPE) {
            if (containsTerm(text, term)) {
                return Optional.of(GuideScope.OUT_OF_SCOPE);
            }
        }
        for (String term : HIGH_RISK) {
            if (containsTerm(text, term)) {
                return Optional.of(GuideScope.HIGH_RISK);
            }
        }
        return Optional.empty();
    }

    /** Whole-word/phrase match on normalized text; "term*" also matches as a word prefix. */
    static boolean containsTerm(String normalizedText, String term) {
        boolean prefix = term.endsWith("*");
        String t = InputSanitizer.normalizeKey(prefix ? term.substring(0, term.length() - 1) : term);
        return normalizedText.contains(" " + t + (prefix ? "" : " "));
    }
}
