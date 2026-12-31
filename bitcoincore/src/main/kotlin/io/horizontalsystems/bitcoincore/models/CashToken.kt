package io.horizontalsystems.bitcoincore.models

import io.horizontalsystems.bitcoincore.extensions.hexToByteArray
import io.horizontalsystems.bitcoincore.extensions.toHexString
import io.horizontalsystems.bitcoincore.extensions.toReversedByteArray
import io.horizontalsystems.bitcoincore.extensions.toReversedHex
import io.horizontalsystems.bitcoincore.io.BitcoinInput
import io.horizontalsystems.bitcoincore.io.BitcoinOutput
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * The token of an output on Bitcoin Cash. It is written in front of the locking script.
 * https://github.com/cashtokens/cashtokens
 *
 *  Size        Field                Description
 *  ====        =====                ===========
 *  1 byte      Prefix               0xEF
 *  32 bytes    Category             Id of the token
 *  1 byte      Bitfield             Which of the next fields are there, and the capability of the NFT
 *  VarInt      CommitmentLength     Only for an NFT with a commitment
 *  Variable    Commitment           Only for an NFT with a commitment
 *  VarInt      Amount               Only when there are fungible tokens
 */
data class CashToken(
    val category: String,
    val amount: Long,
    val nft: Nft? = null
) {

    data class Nft(val capability: Capability, val commitment: String = "")

    enum class Capability { None, Mutable, Minting }

    fun serialize(): ByteArray {
        val commitment = nft?.commitment?.hexToByteArray() ?: byteArrayOf()

        var bitfield = 0
        if (nft != null) bitfield = hasNft or nft.capability.ordinal
        if (commitment.isNotEmpty()) bitfield = bitfield or hasCommitment
        if (amount > 0) bitfield = bitfield or hasAmount

        val output = BitcoinOutput()
            .writeByte(prefix)
            .write(category.toReversedByteArray())
            .writeByte(bitfield)
        if (commitment.isNotEmpty()) output.writeVarInt(commitment.size.toLong()).write(commitment)
        if (amount > 0) output.writeVarInt(amount)

        return output.toByteArray()
    }

    companion object {
        private const val prefix = 0xef
        private const val hasCommitment = 0x40
        private const val hasNft = 0x20
        private const val hasAmount = 0x10

        fun parse(lockingScript: ByteArray): CashToken? {
            if (lockingScript.firstOrNull() != prefix.toByte()) return null

            val token = try {
                read(BitcoinInput(ByteArrayInputStream(lockingScript, 1, lockingScript.size)), lockingScript.size)
            } catch (e: IOException) {
                null
            } ?: return null

            // There is only one valid way to write a token, any other is a script that no one can spend
            val serialized = token.serialize()
            return token.takeIf { serialized.contentEquals(lockingScript.copyOf(serialized.size)) }
        }

        private fun read(input: BitcoinInput, maxSize: Int): CashToken? {
            val category = input.readBytes(32).toReversedHex()
            val bitfield = input.readUnsignedByte()

            val nft = if (bitfield and hasNft != 0) {
                val capability = Capability.values().getOrNull(bitfield and 0x0f) ?: return null
                val commitmentSize = if (bitfield and hasCommitment != 0) input.readVarInt() else 0
                if (commitmentSize !in 0..maxSize) return null

                Nft(capability, input.readBytes(commitmentSize.toInt()).toHexString())
            } else {
                null
            }
            val amount = if (bitfield and hasAmount != 0) input.readVarInt() else 0
            if (nft == null && amount == 0L) return null

            return CashToken(category, amount, nft)
        }
    }
}
