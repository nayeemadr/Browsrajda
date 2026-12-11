package com.example.storage

import com.example.model.VaultAccount
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

object VaultXlsxGenerator {
    fun buildAccountsXlsxBytes(accounts: List<VaultAccount>): ByteArray {
        val rows = mutableListOf<List<Any>>(
            listOf("#", "Phone Number", "Password", "2FA Key", "Initial Gmail", "Temp Mail", "Username", "Country", "Created At")
        )
        accounts.forEachIndexed { idx, acc ->
            val country = acc.country.ifBlank { "US" }
            rows.add(
                listOf(
                    idx + 1,
                    acc.phone,
                    acc.password,
                    acc.twoFaKey,
                    acc.initialGmail,
                    acc.email,
                    acc.username,
                    country,
                    acc.createdAt,
                )
            )
        }

        val worksheetXml = buildWorksheetXml(rows)
        val entries = listOf(
            "[Content_Types].xml" to (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                    "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                    "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                    "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                    "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                    "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
                    "</Types>"
                ).toByteArray(Charsets.UTF_8),
            "_rels/.rels" to (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
                    "</Relationships>"
                ).toByteArray(Charsets.UTF_8),
            "xl/workbook.xml" to (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
                    "<sheets><sheet name=\"Meta Vault\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" +
                    "</workbook>"
                ).toByteArray(Charsets.UTF_8),
            "xl/_rels/workbook.xml.rels" to (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                    "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
                    "</Relationships>"
                ).toByteArray(Charsets.UTF_8),
            "xl/styles.xml" to (
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
                    "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
                    "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
                    "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
                    "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
                    "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>" +
                    "</styleSheet>"
                ).toByteArray(Charsets.UTF_8),
            "xl/worksheets/sheet1.xml" to worksheetXml.toByteArray(Charsets.UTF_8),
        )
        return createZipStore(entries)
    }

    private fun buildWorksheetXml(rows: List<List<Any>>): String {
        val sb = StringBuilder()
        rows.forEachIndexed { rowIdx, row ->
            val r = rowIdx + 1
            sb.append("<row r=\"").append(r).append("\">")
            row.forEachIndexed { colIdx, cell ->
                val ref = "${colLetters(colIdx)}$r"
                if (cell is Number) {
                    sb.append("<c r=\"").append(ref).append("\"><v>").append(cell).append("</v></c>")
                } else {
                    sb.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"")
                    if (rowIdx == 0) sb.append(" s=\"1\"")
                    sb.append("><is><t xml:space=\"preserve\">")
                    sb.append(xmlEscape(cell.toString()))
                    sb.append("</t></is></c>")
                }
            }
            sb.append("</row>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<cols>" +
            "<col min=\"1\" max=\"1\" width=\"6\" customWidth=\"1\"/>" +
            "<col min=\"2\" max=\"2\" width=\"18\" customWidth=\"1\"/>" +
            "<col min=\"3\" max=\"3\" width=\"18\" customWidth=\"1\"/>" +
            "<col min=\"4\" max=\"4\" width=\"38\" customWidth=\"1\"/>" +
            "<col min=\"5\" max=\"5\" width=\"28\" customWidth=\"1\"/>" +
            "<col min=\"6\" max=\"6\" width=\"28\" customWidth=\"1\"/>" +
            "<col min=\"7\" max=\"7\" width=\"18\" customWidth=\"1\"/>" +
            "<col min=\"8\" max=\"8\" width=\"10\" customWidth=\"1\"/>" +
            "<col min=\"9\" max=\"9\" width=\"24\" customWidth=\"1\"/>" +
            "</cols>" +
            "<sheetData>$sb</sheetData>" +
            "</worksheet>"
    }

    private fun colLetters(colIndex: Int): String {
        val sb = StringBuilder()
        var n = colIndex + 1
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.insert(0, ('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    private fun xmlEscape(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun createZipStore(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bodyOut = ByteArrayOutputStream()
        val centralOut = ByteArrayOutputStream()
        var offset = 0
        for ((name, data) in entries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val crc32 = CRC32().apply { update(data) }
            val crc = crc32.value.toInt()
            val size = data.size

            val local = ByteBuffer.allocate(nameBytes.size + 30).order(ByteOrder.LITTLE_ENDIAN)
            local.putInt(0x04034B50)
            local.putShort(20)
            local.putShort(2048)
            local.putShort(0)
            local.putShort(0)
            local.putShort(21537)
            local.putInt(crc)
            local.putInt(size)
            local.putInt(size)
            local.putShort(nameBytes.size.toShort())
            local.putShort(0)
            local.put(nameBytes)
            val localArr = local.array()
            bodyOut.write(localArr)
            bodyOut.write(data)

            val central = ByteBuffer.allocate(nameBytes.size + 46).order(ByteOrder.LITTLE_ENDIAN)
            central.putInt(0x02014B50)
            central.putShort(20)
            central.putShort(20)
            central.putShort(2048)
            central.putShort(0)
            central.putShort(0)
            central.putShort(21537)
            central.putInt(crc)
            central.putInt(size)
            central.putInt(size)
            central.putShort(nameBytes.size.toShort())
            central.putShort(0)
            central.putShort(0)
            central.putShort(0)
            central.putShort(0)
            central.putInt(0)
            central.putInt(offset)
            central.put(nameBytes)
            centralOut.write(central.array())

            offset += localArr.size + size
        }
        val centralArr = centralOut.toByteArray()
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        eocd.putInt(0x06054B50)
        eocd.putShort(0)
        eocd.putShort(0)
        eocd.putShort(entries.size.toShort())
        eocd.putShort(entries.size.toShort())
        eocd.putInt(centralArr.lengthOrSize())
        eocd.putInt(offset)
        eocd.putShort(0)

        return ByteArrayOutputStream().apply {
            write(bodyOut.toByteArray())
            write(centralArr)
            write(eocd.array())
        }.toByteArray()
    }

    private fun ByteArray.lengthOrSize(): Int = this.size
}

object TotpCodeGenerator {
    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun generateCode(secret: String, timestampMs: Long = System.currentTimeMillis()): String {
        val cleaned = secret.uppercase(Locale.ROOT)
            .replace(Regex("[\\s\\-_]"), "")
            .replace("=", "")
            .filter { BASE32.contains(it) }
        if (cleaned.length < 8) return "------"

        val bits = StringBuilder(cleaned.length * 5)
        for (ch in cleaned) {
            val idx = BASE32.indexOf(ch)
            bits.append(idx.toString(2).padStart(5, '0'))
        }
        val keyBytes = ByteArray(bits.length / 8)
        for (i in keyBytes.indices) {
            keyBytes[i] = bits.substring(i * 8, i * 8 + 8).toInt(2).toByte()
        }
        val counter = (timestampMs / 1000L) / 30L
        val counterBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(counter).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hmac = mac.doFinal(counterBytes)
        val offset = hmac.last().toInt() and 0x0F
        val binary = ((hmac[offset].toInt() and 0x7F) shl 24) or
            ((hmac[offset + 1].toInt() and 0xFF) shl 16) or
            ((hmac[offset + 2].toInt() and 0xFF) shl 8) or
            (hmac[offset + 3].toInt() and 0xFF)
        val otp = binary % 10.0.pow(6.0).toInt()
        return otp.toString().padStart(6, '0')
    }

    fun secondsRemaining(timestampMs: Long = System.currentTimeMillis()): Int {
        val sec = (timestampMs / 1000L) % 30L
        return (30L - sec).toInt()
    }
}
