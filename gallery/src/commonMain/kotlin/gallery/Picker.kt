package gallery

import io.github.hshevin.marki.design.*

internal fun Ui.exampleColorPicker(model: GalleryModel) {
    colorPicker("ink", model.picker)
    text("color.value", "已确认的 RGBA 分量  " + model.picker.value.toList().joinToString(), tone = Tone.MUTED)
}
