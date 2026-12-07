package com.galeriara.data.encoding

enum class UnsupportedPhotoReason(val description: String) {
    FORMAT("Desteklenmeyen dosya biçimi"),
    SIZE("Boyut sınırını aşan fotoğraf"),
    COLOR("Desteklenmeyen renk profili"),
    HDR("Desteklenmeyen HDR fotoğraf"),
}

class UnsupportedPhotoException(val reason: UnsupportedPhotoReason) : IllegalArgumentException(reason.description)
