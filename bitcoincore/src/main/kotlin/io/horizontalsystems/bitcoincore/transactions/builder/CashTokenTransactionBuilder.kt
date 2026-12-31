package io.horizontalsystems.bitcoincore.transactions.builder

import io.horizontalsystems.bitcoincore.core.IPublicKeyManager
import io.horizontalsystems.bitcoincore.core.ITransactionDataSorterFactory
import io.horizontalsystems.bitcoincore.managers.UnspentOutputProvider
import io.horizontalsystems.bitcoincore.models.Address
import io.horizontalsystems.bitcoincore.models.CashAddress
import io.horizontalsystems.bitcoincore.models.CashToken
import io.horizontalsystems.bitcoincore.models.TransactionDataSortType
import io.horizontalsystems.bitcoincore.models.TransactionInput
import io.horizontalsystems.bitcoincore.models.TransactionOutput
import io.horizontalsystems.bitcoincore.storage.InputToSign
import io.horizontalsystems.bitcoincore.storage.UnspentOutput
import io.horizontalsystems.bitcoincore.storage.UtxoFilters
import io.horizontalsystems.bitcoincore.transactions.TransactionSizeCalculator
import io.horizontalsystems.bitcoincore.transactions.scripts.ScriptType
import io.horizontalsystems.bitcoincore.utils.IAddressConverter

/**
 * Builds a transaction that sends fungible tokens. The outputs with the token pay for the amount,
 * and outputs with only coins pay the fee.
 */
class CashTokenTransactionBuilder(
    private val unspentOutputProvider: UnspentOutputProvider,
    private val publicKeyManager: IPublicKeyManager,
    private val addressConverter: IAddressConverter,
    private val changeScriptType: ScriptType,
    private val transactionSizeCalculator: TransactionSizeCalculator,
    private val lockTimeSetter: LockTimeSetter,
    private val transactionDataSorterFactory: ITransactionDataSorterFactory
) {

    fun buildTransaction(
        toAddress: String,
        category: String,
        amount: Long,
        feeRate: Int,
        sortType: TransactionDataSortType
    ): MutableTransaction {
        val address = addressConverter.convert(toAddress)
        if ((address as? CashAddress)?.tokenAware != true) throw BuildError.AddressWithoutTokenSupport

        val tokenOutputs = selectTokenOutputs(category, amount)
        val tokenChange = tokenOutputs.sumOf { it.output.cashToken?.amount ?: 0 } - amount
        val changeAddress = addressConverter.convert(publicKeyManager.changePublicKey(), changeScriptType)

        var outputs = listOf(output(address, tokenOutputValue, CashToken(category, amount)))
        if (tokenChange > 0) {
            outputs = outputs + output(changeAddress, tokenOutputValue, CashToken(category, tokenChange))
        }

        val unspentOutputs = addOutputsForFee(tokenOutputs, outputs, feeRate)
        val change = output(changeAddress, 0)
        change.value = remainder(unspentOutputs, outputs + change, feeRate)
        if (change.value >= minChangeValue) {
            outputs = outputs + change
        }

        val mutableTransaction = MutableTransaction()
        val sorter = transactionDataSorterFactory.sorter(sortType)
        sorter.sortUnspents(unspentOutputs).forEach {
            val input = TransactionInput(it.output.transactionHash, it.output.index.toLong(), sequence = 0xfffffffe)
            mutableTransaction.addInput(InputToSign(input, it.output, it.publicKey))
        }
        mutableTransaction.outputs = sorter.sortOutputs(outputs).onEachIndexed { index, output ->
            output.index = index
        }
        lockTimeSetter.setLockTime(mutableTransaction)

        return mutableTransaction
    }

    private fun selectTokenOutputs(category: String, amount: Long): List<UnspentOutput> {
        if (amount <= 0) throw BuildError.InvalidAmount

        val selected = mutableListOf<UnspentOutput>()
        var selectedAmount = 0L

        // The largest first, for fewer inputs and a lower fee
        unspentOutputProvider.getSpendableCashTokenUtxo()
            .filter { it.output.cashToken?.category == category && it.output.cashToken?.nft == null }
            .sortedByDescending { it.output.cashToken?.amount }
            .forEach {
                if (selectedAmount < amount) {
                    selected.add(it)
                    selectedAmount += it.output.cashToken?.amount ?: 0
                }
            }

        if (selectedAmount < amount) throw BuildError.InsufficientTokens

        return selected
    }

    private fun addOutputsForFee(
        tokenOutputs: List<UnspentOutput>,
        outputs: List<TransactionOutput>,
        feeRate: Int
    ): List<UnspentOutput> {
        val selected = tokenOutputs.toMutableList()
        val unspentOutputs = unspentOutputProvider.getSpendableUtxo(UtxoFilters())
            .sortedByDescending { it.output.value }
            .iterator()

        while (remainder(selected, outputs, feeRate) < 0) {
            if (!unspentOutputs.hasNext()) throw BuildError.InsufficientCoinsForFee
            selected.add(unspentOutputs.next())
        }

        return selected
    }

    private fun remainder(unspentOutputs: List<UnspentOutput>, outputs: List<TransactionOutput>, feeRate: Int): Long {
        val fee = transactionSizeCalculator.transactionSize(unspentOutputs.map { it.output }, outputs) * feeRate

        return unspentOutputs.sumOf { it.output.value } - outputs.sumOf { it.value } - fee
    }

    private fun output(address: Address, value: Long, cashToken: CashToken? = null): TransactionOutput {
        return TransactionOutput(
            value = value,
            index = 0,
            script = (cashToken?.serialize() ?: byteArrayOf()) + address.lockingScript,
            type = address.scriptType,
            address = address.stringValue,
            lockingScriptPayload = address.lockingScriptPayload
        )
    }

    sealed class BuildError : Exception() {
        object AddressWithoutTokenSupport : BuildError()
        object InvalidAmount : BuildError()
        object InsufficientTokens : BuildError()
        object InsufficientCoinsForFee : BuildError()
    }

    companion object {
        // Nodes do not relay smaller outputs. An output with a token is larger than one without
        private const val tokenOutputValue = 1000L
        private const val minChangeValue = 546L
    }
}
