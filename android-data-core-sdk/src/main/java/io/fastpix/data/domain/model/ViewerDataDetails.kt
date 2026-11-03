package io.fastpix.data.domain.model

/**
 * Viewer details supplied by the integrating app.
 * All fields are pass-through: the SDK forwards them unchanged and never computes or defaults them.
 * Leave a field null when unknown; blank values are dropped and never sent.
 */
data class ViewerDataDetails(
    /** Free text, e.g. "Premium Annual" */
    val viewerPlan: String? = null,
    /** Expected values: free, paid, trial */
    val viewerPlanCategory: String? = null,
    /** Expected values: active, expired, cancelled */
    val viewerPlanStatus: String? = null,
)
