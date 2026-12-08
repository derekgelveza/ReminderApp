package com.derekgelvez.user.ai;

import com.derekgelvez.user.model.GuideScope;
import com.derekgelvez.user.model.VideoLink;

import java.util.List;

/** A validated guide, ready to save and return. */
public record GuideDraft(
        GuideScope scope,
        String summary,
        List<String> steps,
        List<String> toolsAndSupplies,
        List<String> safetyNotes,
        String videoSearchQuery,
        List<VideoLink> videos,
        boolean fromModel
) {
    public GuideDraft withVideos(List<VideoLink> v) {
        return new GuideDraft(scope, summary, steps, toolsAndSupplies, safetyNotes, videoSearchQuery, v, fromModel);
    }

    public static GuideDraft highRisk() {
        return new GuideDraft(GuideScope.HIGH_RISK,
                "This job can cause serious injury or property damage if done wrong. We recommend hiring a licensed professional.",
                List.of(), List.of(),
                List.of("Contact a licensed, insured professional for this job.",
                        "If you smell gas, see sparks or smoke, leave the area and call emergency services."),
                null, List.of(), false);
    }

    public static GuideDraft outOfScope() {
        return new GuideDraft(GuideScope.OUT_OF_SCOPE,
                "Guides are only available for everyday maintenance and errand tasks.",
                List.of(), List.of(), List.of(), null, List.of(), false);
    }

    /** Used when the model is unavailable or its output fails validation. Not cached. */
    public static GuideDraft fallback(String title, List<String> prepItems) {
        return new GuideDraft(GuideScope.IN_SCOPE,
                "A general starting point. A detailed guide couldn't be generated right now.",
                List.of("Read the owner's manual or product instructions for this task.",
                        "Gather the tools and supplies you need before you start.",
                        "Set up a clean, well-lit work area.",
                        "Work one step at a time and check the result before putting tools away."),
                prepItems,
                List.of("Stop and consult the manufacturer's instructions or a professional if anything is unclear."),
                title, List.of(), false);
    }
}
