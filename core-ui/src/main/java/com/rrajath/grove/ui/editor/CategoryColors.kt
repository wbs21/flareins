package com.rrajath.grove.coreui.ui.editor

import androidx.compose.ui.graphics.Color
import com.rrajath.grove.coremodel.attach.AttachmentCategory
import com.rrajath.grove.coreui.ui.theme.GroveColors

/** Badge colors per category (tech design 4.5). */
fun categoryColors(c: GroveColors, category: AttachmentCategory): Pair<Color, Color> = when (category) {
    AttachmentCategory.DOCUMENT -> c.red to c.redSoft
    AttachmentCategory.IMAGE -> c.blue to c.blueSoft
    AttachmentCategory.AUDIO -> c.violet to c.violetSoft
    AttachmentCategory.VIDEO -> c.amber to c.amberSoft
    AttachmentCategory.ARCHIVE -> c.green to c.greenSoft
    AttachmentCategory.GENERIC -> c.ink2 to c.surface3
}
