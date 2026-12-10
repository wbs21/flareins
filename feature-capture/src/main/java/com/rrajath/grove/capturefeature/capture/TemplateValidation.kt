package com.rrajath.grove.capturefeature.capture

import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreui.capture.FilenameValidation

/** Validation state for one [CaptureTemplate]: target-filename + placeholder checks. */
data class TemplateIssues(
    /** [CaptureTemplate.targetFile] error. */
    val filenameError: UiText? = null,
    /** Distinct unsupported `%...` tokens found in the template body. */
    val invalidPlaceholders: List<String>,
) {
    val count: Int get() = listOfNotNull(filenameError).size + invalidPlaceholders.size
    val hasErrors: Boolean get() = count > 0
}

object TemplateValidator {
    fun validate(template: CaptureTemplate): TemplateIssues =
        validate(template.targetFile, template.template)

    fun validate(targetFile: String, templateText: String): TemplateIssues = TemplateIssues(
        filenameError = FilenameValidation.errorFor(targetFile),
        invalidPlaceholders = PlaceholderExpander.findInvalid(templateText).map { it.token }.distinct(),
    )
}
