package com.nevaglass.cam.core

import java.io.OutputStream

/**
 * Format Motion Photo Android (dikenali Google Foto): satu file JPEG berisi metadata XMP,
 * diikuti video MP4 yang ditempel di akhir file.
 */
object MotionPhoto {
    private const val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"

    fun xmp(videoLength: Long, presentationUs: Long): String =
        """<x:xmpmeta xmlns:x="adobe:ns:meta/">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
    xmlns:Container="http://ns.google.com/photos/1.0/container/"
    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
    GCamera:MotionPhoto="1"
    GCamera:MotionPhotoVersion="1"
    GCamera:MotionPhotoPresentationTimestampUs="$presentationUs"
    GCamera:MicroVideo="1"
    GCamera:MicroVideoVersion="1"
    GCamera:MicroVideoOffset="$videoLength"
    GCamera:MicroVideoPresentationTimestampUs="$presentationUs">
   <Container:Directory>
    <rdf:Seq>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/>
     </rdf:li>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/>
     </rdf:li>
    </rdf:Seq>
   </Container:Directory>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>"""

    /** Posisi penyisipan: setelah SOI dan setelah segmen APP0/APP1 (JFIF/Exif) yang sudah ada. */
    fun insertionPoint(jpeg: ByteArray): Int {
        require(jpeg.size > 4 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { "bukan JPEG" }
        var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val marker = jpeg[i + 1].toInt() and 0xff
            if (marker != 0xE0 && marker != 0xE1) break
            val len = ((jpeg[i + 2].toInt() and 0xff) shl 8) or (jpeg[i + 3].toInt() and 0xff)
            val isXmp = marker == 0xE1 && i + 4 + XMP_HEADER.length <= jpeg.size &&
                String(jpeg, i + 4, XMP_HEADER.length, Charsets.ISO_8859_1) == XMP_HEADER
            require(!isXmp) { "JPEG sudah punya XMP" }
            i += 2 + len
        }
        return i
    }

    /** Tulis file Motion Photo lengkap. [video] disalin lewat stream agar hemat memori. */
    fun write(out: OutputStream, jpeg: ByteArray, videoLength: Long, presentationUs: Long, video: (OutputStream) -> Unit) {
        val at = insertionPoint(jpeg)
        val payload = (XMP_HEADER + xmp(videoLength, presentationUs)).toByteArray(Charsets.UTF_8)
        val segLen = payload.size + 2
        require(segLen <= 0xFFFF)
        out.write(jpeg, 0, at)
        out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (segLen shr 8).toByte(), segLen.toByte()))
        out.write(payload)
        out.write(jpeg, at, jpeg.size - at)
        video(out)
    }
}
