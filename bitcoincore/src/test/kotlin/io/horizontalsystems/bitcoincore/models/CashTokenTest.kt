package io.horizontalsystems.bitcoincore.models

import io.horizontalsystems.bitcoincore.extensions.hexToByteArray
import io.horizontalsystems.bitcoincore.extensions.toHexString
import io.horizontalsystems.bitcoincore.models.CashToken.Capability
import io.horizontalsystems.bitcoincore.models.CashToken.Nft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CashTokenTest {
    private val category = "905c7a59452f4d2bad9a5d4938dd1c3e08aa77148b34d42ec5d5b7e419216e70"
    private val start = "ef706e2119e4b7d5c52ed4348b1477aa083e1cdd38495d9aad2b4d2f45597a5c90"
    private val script = "76a914111111111111111111111111111111111111111188ac"

    private fun parse(token: String) = CashToken.parse((start + token + script).hexToByteArray())

    private fun assertToken(serialized: String, token: CashToken) {
        assertEquals(start + serialized, token.serialize().toHexString())
        assertEquals(token, parse(serialized))
    }

    @Test
    fun testAmounts() {
        assertToken("1001", CashToken(category, 1))
        assertToken("10fc", CashToken(category, 252))
        assertToken("10fdfd00", CashToken(category, 253))
        assertToken("10fdffff", CashToken(category, 65535))
        assertToken("10fe00000100", CashToken(category, 65536))
        assertToken("10feffffff7f", CashToken(category, 2147483647))
        assertToken("10fe00000080", CashToken(category, 2147483648))
        assertToken("10feffffffff", CashToken(category, 4294967295))
        assertToken("10ff0000000001000000", CashToken(category, 4294967296))
        assertToken("10ffffffffffffffff7f", CashToken(category, Long.MAX_VALUE))
    }

    @Test
    fun testNfts() {
        assertToken("20", CashToken(category, 0, Nft(Capability.None)))
        assertToken("21", CashToken(category, 0, Nft(Capability.Mutable)))
        assertToken("6201cc", CashToken(category, 0, Nft(Capability.Minting, "cc")))
        assertToken("710201ff05", CashToken(category, 5, Nft(Capability.Mutable, "01ff")))
        assertToken("6028" + "cc".repeat(40), CashToken(category, 0, Nft(Capability.None, "cc".repeat(40))))
    }

    @Test
    fun testInvalid() {
        assertNull(parse("00")) // no token at all
        assertNull(parse("1000")) // amount of zero
        assertNull(parse("10ff0000000000000080")) // amount above the largest one
        assertNull(parse("10fdfc00")) // number that is longer than it has to be
        assertNull(parse("10feffff0000"))
        assertNull(parse("9001")) // reserved bit
        assertNull(parse("1101")) // capability without an NFT
        assertNull(parse("23")) // unknown capability
        assertNull(parse("40" + "01cc")) // commitment without an NFT
        assertNull(parse("6000")) // empty commitment
        assertNull(parse("60feffffff7f")) // commitment that is not there

        assertNull(CashToken.parse(byteArrayOf()))
        assertNull(CashToken.parse(script.hexToByteArray()))
        assertNull(CashToken.parse(start.hexToByteArray()))
        assertNull(CashToken.parse((start + "10fe0000").hexToByteArray()))
    }

    @Test
    fun testTransactionInfo() {
        val token = CashToken(category, 150, Nft(Capability.Minting, "01ff"))
        val transactionInfo = TransactionInfo(
            uid = "uid",
            transactionHash = "hash",
            transactionIndex = 0,
            inputs = listOf(TransactionInputInfo(true, 1000, "address", token), TransactionInputInfo(true, 2000, "address")),
            outputs = listOf(TransactionOutputInfo(true, false, 1000, "address", null, cashToken = token), TransactionOutputInfo(true, true, 1000, "address", null)),
            amount = 1000,
            type = TransactionType.Outgoing,
            fee = 1000,
            blockHeight = 1,
            timestamp = 1,
            status = TransactionStatus.RELAYED
        )
        val restored = TransactionInfo(transactionInfo.serialize())

        assertEquals(listOf(token, null), restored.inputs.map { it.cashToken })
        assertEquals(listOf(token, null), restored.outputs.map { it.cashToken })
    }
}
