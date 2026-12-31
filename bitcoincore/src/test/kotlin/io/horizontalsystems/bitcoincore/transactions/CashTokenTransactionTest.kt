package io.horizontalsystems.bitcoincore.transactions

import com.nhaarman.mockitokotlin2.any
import com.nhaarman.mockitokotlin2.mock
import com.nhaarman.mockitokotlin2.whenever
import io.horizontalsystems.bitcoincore.core.DataProvider
import io.horizontalsystems.bitcoincore.core.IPublicKeyManager
import io.horizontalsystems.bitcoincore.core.IStorage
import io.horizontalsystems.bitcoincore.core.PluginManager
import io.horizontalsystems.bitcoincore.core.TransactionDataSorterFactory
import io.horizontalsystems.bitcoincore.core.Wallet
import io.horizontalsystems.bitcoincore.extensions.hexToByteArray
import io.horizontalsystems.bitcoincore.extensions.toHexString
import io.horizontalsystems.bitcoincore.extensions.toReversedHex
import io.horizontalsystems.bitcoincore.io.BitcoinInputMarkable
import io.horizontalsystems.bitcoincore.managers.UnspentOutputProvider
import io.horizontalsystems.bitcoincore.models.BalanceInfo
import io.horizontalsystems.bitcoincore.models.BlockInfo
import io.horizontalsystems.bitcoincore.models.CashToken
import io.horizontalsystems.bitcoincore.models.PublicKey
import io.horizontalsystems.bitcoincore.models.Transaction
import io.horizontalsystems.bitcoincore.models.TransactionDataSortType
import io.horizontalsystems.bitcoincore.models.TransactionInfo
import io.horizontalsystems.bitcoincore.models.TransactionInput
import io.horizontalsystems.bitcoincore.models.TransactionMetadata
import io.horizontalsystems.bitcoincore.models.TransactionOutput
import io.horizontalsystems.bitcoincore.models.TransactionType
import io.horizontalsystems.bitcoincore.network.Network
import io.horizontalsystems.bitcoincore.rbf.ReplacementTransactionBuilder
import io.horizontalsystems.bitcoincore.rbf.ReplacementType
import io.horizontalsystems.bitcoincore.serializers.TransactionSerializer
import io.horizontalsystems.bitcoincore.storage.FullTransaction
import io.horizontalsystems.bitcoincore.storage.FullTransactionInfo
import io.horizontalsystems.bitcoincore.storage.InputToSign
import io.horizontalsystems.bitcoincore.storage.InputWithPreviousOutput
import io.horizontalsystems.bitcoincore.storage.UnspentOutput
import io.horizontalsystems.bitcoincore.storage.UtxoFilters
import io.horizontalsystems.bitcoincore.transactions.builder.CashTokenTransactionBuilder
import io.horizontalsystems.bitcoincore.transactions.builder.CashTokenTransactionBuilder.BuildError
import io.horizontalsystems.bitcoincore.transactions.builder.EcdsaInputSigner
import io.horizontalsystems.bitcoincore.transactions.builder.LockTimeSetter
import io.horizontalsystems.bitcoincore.transactions.builder.MutableTransaction
import io.horizontalsystems.bitcoincore.transactions.builder.SchnorrInputSigner
import io.horizontalsystems.bitcoincore.transactions.builder.TransactionSigner
import io.horizontalsystems.bitcoincore.transactions.extractors.MyOutputsCache
import io.horizontalsystems.bitcoincore.transactions.extractors.TransactionExtractor
import io.horizontalsystems.bitcoincore.transactions.extractors.TransactionMetadataExtractor
import io.horizontalsystems.bitcoincore.transactions.extractors.TransactionOutputProvider
import io.horizontalsystems.bitcoincore.transactions.scripts.ScriptType
import io.horizontalsystems.bitcoincore.transactions.scripts.Sighash
import io.horizontalsystems.bitcoincore.utils.CashAddressConverter
import io.horizontalsystems.hdwalletkit.HDExtendedKey
import io.horizontalsystems.hdwalletkit.HDWallet
import io.horizontalsystems.hdwalletkit.Mnemonic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.experimental.or

class CashTokenTransactionTest {
    private val musd = "905c7a59452f4d2bad9a5d4938dd1c3e08aa77148b34d42ec5d5b7e419216e70"
    private val other = "201f1e1d1c1b1a191817161514131211100f0e0d0c0b0a090807060504030201".chunked(2).reversed().joinToString("")

    private val words = List(11) { "abandon" } + "about"
    private val wallet = Wallet(HDWallet(HDExtendedKey(Mnemonic().toSeed(words, ""), HDWallet.Purpose.BIP44).key, 145, HDWallet.Purpose.BIP44), 20)
    private val changeKey = wallet.publicKey(0, 7, false)

    private val network = mock<Network> {
        on { sigHashForked }.thenReturn(true)
        on { sigHashValue }.thenReturn(Sighash.FORKID or Sighash.ALL)
    }
    private val signer = TransactionSigner(EcdsaInputSigner(wallet, network), SchnorrInputSigner(wallet))

    private val storage = mock<IStorage>()
    private val publicKeyManager = mock<IPublicKeyManager> {
        on { changePublicKey() }.thenReturn(changeKey)
    }
    private val converter = CashAddressConverter("bitcoincash")
    private val unspentOutputProvider = UnspentOutputProvider(storage, 0, PluginManager())
    private val builder = CashTokenTransactionBuilder(
        unspentOutputProvider, publicKeyManager, converter, ScriptType.P2PKH, TransactionSizeCalculator(), LockTimeSetter(storage), TransactionDataSorterFactory()
    )

    // A payment that was built and signed with libauth. It spends 100 MUSD, an NFT with 5 tokens and a coin
    private val previousTransactions = listOf(
            "0200000001010101010101010101010101010101010101010101010101010101010101010100000000020100ffffffff02d2" +
            "0400000000000017a914070707070707070707070707070707070707070787e80300000000000040ef706e2119e4b7d5c52e" +
            "d4348b1477aa083e1cdd38495d9aad2b4d2f45597a5c9010fe00e1f50576a914086a977c7dad32a56996af2ce90a727238d4" +
            "899888ac00000000",
            "0200000001020202020202020202020202020202020202020202020202020202020202020201000000020101ffffffff02d2" +
            "0400000000000017a91407070707070707070707070707070707070707078720030000000000003fef201f1e1d1c1b1a1918" +
            "17161514131211100f0e0d0c0b0a090807060504030201710201ff0576a914bc0a5ae6adde572ff907ca8a1cc9156bf30751" +
            "6b88ac00000000",
            "0200000001030303030303030303030303030303030303030303030303030303030303030302000000020102ffffffff01c8" +
            "af0000000000001976a914ed8539f4ace957235abdf9c3c102be7ef74078cd88ac00000000"
    )
    private val signedTransaction =
            "0200000003f5e7198f864b9fed1508e2c38429a0396eb246cf9571b2defd6498401e6f0a74010000006a4730440220079ecc" +
            "cb35a72563091ee100069fe3862e58f3b7868e9dbace7366207ebb527a02203bb769f6a7d79f2a5af262f6a0e0d3aa501b88" +
            "6c1363658cd8ecb311ec7fb8ca412102bbe7dbcdf8b2261530a867df7180b17a90b482f74f2736b8a30d3f756e42e217feff" +
            "ffffbd73e91c153dd4fa0acfff8379cd8b584512c059876ceccfafbd467d20bd47fc010000006a47304402205c70c3806c30" +
            "2bf7c1953212f30c5308ec7cf02024b595a06822763c510d872c02200da9aac7f4a192e8e911ca245cef448a0db5be365b66" +
            "674f52fab9e980ff5b4141210361ca848a594d2a20710dc57b6c412b28edf97806b1c90e6ddbe4767bac4e39c2feffffff23" +
            "91caf1372821039f50d52c12071d5d57fed57356a235623d62fbd9a4345c45000000006a4730440220110b28e9f7974ac3e3" +
            "f19e79d8c3418e472fae29246eea9d8d07f282ce37358902200737e836250666d1cac0b0f1992ac3bc070b4dedad5ca6a850" +
            "f1b5020ef5ee8f412103f21ac096d8f3e464ddcb5aac977acdf4ca168ebcdbfe8379b1c443d1b9e50937feffffff04e80300" +
            "000000000040ef706e2119e4b7d5c52ed4348b1477aa083e1cdd38495d9aad2b4d2f45597a5c9010fe204bbc0076a9141111" +
            "11111111111111111111111111111111111188ace80300000000000049ef201f1e1d1c1b1a191817161514131211100f0e0d" +
            "0c0b0a090807060504030201710201ff05aa2033333333333333333333333333333333333333333333333333333333333333" +
            "3387e80300000000000040ef706e2119e4b7d5c52ed4348b1477aa083e1cdd38495d9aad2b4d2f45597a5c9010fee0953905" +
            "76a9140f7ccfb41439964c42e9fb881c88afd8df38ad2c88acf8a70000000000001976a9140f7ccfb41439964c42e9fb881c" +
            "88afd8df38ad2c88acbe120600"

    private fun deserialize(transaction: String) = TransactionSerializer.deserialize(BitcoinInputMarkable(transaction.hexToByteArray()))

    private fun extract(transaction: FullTransaction, keys: List<PublicKey>, cashTokens: Boolean = true) {
        whenever(storage.getPublicKeyByKeyOrKeyHash(any())).thenAnswer { call ->
            keys.firstOrNull { it.publicKeyHash.contentEquals(call.getArgument<ByteArray>(0)) }
        }
        val metadataExtractor = TransactionMetadataExtractor(MyOutputsCache(), TransactionOutputProvider(storage))
        TransactionExtractor(converter, storage, PluginManager(), metadataExtractor, cashTokens).extract(transaction)
    }

    @Test
    fun testExtract() {
        val transaction = deserialize(previousTransactions[0])
        extract(transaction, listOf(wallet.publicKey(0, 0, true)))

        val output = transaction.outputs[1]
        assertTrue(transaction.header.isMine)
        assertEquals("0/0/0", output.publicKeyPath)
        assertEquals(ScriptType.P2PKH, output.scriptType)
        assertEquals("bitcoincash:qqyx49mu0kkn9ftfj6hje6g2wfer34yfnq5tahq3q6", output.address)
        assertEquals(CashToken(musd, 100000000), output.cashToken)
        assertNull(transaction.outputs[0].cashToken)
        assertEquals(previousTransactions[0], TransactionSerializer.serialize(transaction).toHexString())
    }

    @Test
    fun testExtract_networkWithoutTokens() {
        val transaction = deserialize(previousTransactions[0])
        extract(transaction, listOf(wallet.publicKey(0, 0, true)), cashTokens = false)

        assertEquals(false, transaction.header.isMine)
        assertEquals(ScriptType.UNKNOWN, transaction.outputs[1].scriptType)
    }

    @Test
    fun testSign() {
        val keys = listOf(wallet.publicKey(0, 0, true), wallet.publicKey(0, 5, true), wallet.publicKey(0, 3, false))
        val signed = deserialize(signedTransaction)

        val transaction = MutableTransaction()
        transaction.transaction.lockTime = signed.header.lockTime
        transaction.outputs = signed.outputs
        signed.inputs.forEachIndexed { index, input ->
            val previousTransaction = deserialize(previousTransactions[index])
            extract(previousTransaction, keys)
            assertEquals(input.previousOutputTxHash.toReversedHex(), previousTransaction.header.hash.toReversedHex())

            input.sigScript = byteArrayOf()
            transaction.addInput(InputToSign(input, previousTransaction.outputs[input.previousOutputIndex.toInt()], keys[index]))
        }
        signer.sign(transaction)

        assertEquals(signedTransaction, TransactionSerializer.serialize(transaction.build()).toHexString())
    }

    private fun unspentOutput(value: Long, token: CashToken? = null, status: Int = Transaction.Status.RELAYED): UnspentOutput {
        val key = wallet.publicKey(0, 0, true)
        val address = converter.convert(key, ScriptType.P2PKH)
        val output = TransactionOutput(
            value, 0, (token?.serialize() ?: byteArrayOf()) + address.lockingScript, ScriptType.P2PKH, address.stringValue, address.lockingScriptPayload, key
        )
        output.transactionHash = ByteArray(32) { (value + (token?.amount ?: 0)).toByte() }
        return UnspentOutput(output, key, Transaction().apply { this.status = status }, null)
    }

    private fun setUnspentOutputs(vararg unspentOutputs: UnspentOutput) {
        whenever(storage.getUnspentOutputs()).thenReturn(unspentOutputs.toList())
    }

    private fun build(
        amount: Long,
        address: String = "bitcoincash:zqg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zy7m9s3er2",
        feeRate: Int = 1
    ) = builder.buildTransaction(address, musd, amount, feeRate, TransactionDataSortType.Shuffle)

    private fun MutableTransaction.tokens() = outputs.mapNotNull { it.cashToken?.amount }.sorted()
    private fun MutableTransaction.coins() = outputs.filter { it.cashToken == null }.map { it.value }
    private fun MutableTransaction.fee() = inputsToSign.sumOf { it.previousOutput.value } - outputs.sumOf { it.value }

    @Test
    fun testTokensAreApartFromCoins() {
        val coin = unspentOutput(50000)
        val token = unspentOutput(1000, CashToken(musd, 100))
        val nft = unspentOutput(1000, CashToken(musd, 7, CashToken.Nft(CashToken.Capability.None)))
        setUnspentOutputs(coin, token, unspentOutput(1000, CashToken(musd, 20)), unspentOutput(1000, CashToken(other, 5)), nft)

        assertEquals(listOf(coin), unspentOutputProvider.getSpendableUtxo(UtxoFilters()))
        assertEquals(50000, unspentOutputProvider.getBalance().spendable)
        assertEquals(mapOf(musd to BalanceInfo(120, 0, 0), other to BalanceInfo(5, 0, 0)), unspentOutputProvider.getCashTokenBalances())
    }

    @Test
    fun testBalance_notRelayed() {
        val change = unspentOutput(1000, CashToken(musd, 99), Transaction.Status.NEW)
        val nft = unspentOutput(1000, CashToken(musd, 7, CashToken.Nft(CashToken.Capability.None)), Transaction.Status.NEW)
        setUnspentOutputs(change, unspentOutput(1000, CashToken(musd, 20)), unspentOutput(1000, CashToken(other, 5), Transaction.Status.NEW), nft)

        assertEquals(mapOf(musd to BalanceInfo(20, 0, 99), other to BalanceInfo(0, 0, 5)), unspentOutputProvider.getCashTokenBalances())
    }

    @Test
    fun testBuild() {
        setUnspentOutputs(
            unspentOutput(50000),
            unspentOutput(1000, CashToken(musd, 20)),
            unspentOutput(1000, CashToken(musd, 100)),
            unspentOutput(1000, CashToken(musd, 500, CashToken.Nft(CashToken.Capability.Minting))),
            unspentOutput(1000, CashToken(other, 500))
        )
        val transaction = build(60, feeRate = 2)

        assertEquals(listOf(null, CashToken(musd, 100)), transaction.inputsToSign.map { it.previousOutput.cashToken }.sortedBy { it?.amount })
        assertEquals(listOf(40L, 60L), transaction.tokens())
        assertEquals(1, transaction.coins().size)
        assertEquals(listOf(0, 1, 2), transaction.outputs.map { it.index })

        val recipient = transaction.outputs.single { it.cashToken?.amount == 60L }
        assertEquals(1000, recipient.value)
        assertTrue(recipient.lockingScript.toHexString().endsWith("76a914111111111111111111111111111111111111111188ac"))

        // The signed transaction is not larger than the size that the fee was calculated for
        signer.sign(transaction)
        val size = TransactionSerializer.serialize(transaction.build()).size
        assertTrue(transaction.fee() in 2L * size..2L * (size + 6))
    }

    @Test
    fun testBuild_amount() {
        setUnspentOutputs(unspentOutput(50000), unspentOutput(1000, CashToken(musd, 20)), unspentOutput(1000, CashToken(musd, 100)))

        assertEquals(listOf(1L, 119L), build(119).tokens())
        assertEquals(listOf(120L), build(120).tokens())
        assertThrows(BuildError.InsufficientTokens::class.java) { build(121) }
        assertThrows(BuildError.InvalidAmount::class.java) { build(0) }
    }

    @Test
    fun testBuild_fee() {
        val token = unspentOutput(1000, CashToken(musd, 100))
        setUnspentOutputs(token, unspentOutput(50000))
        val feeWithChange = build(100).fee()
        val fee = feeWithChange - 34

        setUnspentOutputs(token, unspentOutput(fee))
        assertEquals(fee, build(100).fee())
        setUnspentOutputs(token, unspentOutput(fee - 1))
        assertThrows(BuildError.InsufficientCoinsForFee::class.java) { build(100) }

        // Change that is too small to be relayed goes to the fee
        setUnspentOutputs(token, unspentOutput(feeWithChange + 546))
        assertEquals(listOf(546L), build(100).coins())
        setUnspentOutputs(token, unspentOutput(feeWithChange + 545))
        assertEquals(listOf<Long>(), build(100).coins())
        assertEquals(feeWithChange + 545, build(100).fee())
    }

    @Test
    fun testBuild_addressWithoutTokenSupport() {
        setUnspentOutputs(unspentOutput(50000), unspentOutput(1000, CashToken(musd, 100)))

        assertThrows(BuildError.AddressWithoutTokenSupport::class.java) {
            build(60, "bitcoincash:qqg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zye3kwllue")
        }
        assertEquals(listOf(40L, 60L), build(60, "bitcoincash:rvenxvenxvenxvenxvenxvenxvenxvenxvenxvenxvenxvenxvenxjphuapr0").tokens())
    }

    @Test
    fun testBalanceUpdateWithoutCoins() {
        val balances = LinkedBlockingQueue<Map<String, BalanceInfo>>()
        val dataProvider = DataProvider(storage, unspentOutputProvider, mock())
        dataProvider.listener = object : DataProvider.Listener {
            override fun onTransactionsUpdate(inserted: List<TransactionInfo>, updated: List<TransactionInfo>) = Unit
            override fun onTransactionsDelete(hashes: List<String>) = Unit
            override fun onLastBlockInfoUpdate(blockInfo: BlockInfo) = Unit
            override fun onBalanceUpdate(balance: BalanceInfo) {
                balances.add(dataProvider.cashTokenBalances)
            }
        }
        assertEquals(mapOf<String, BalanceInfo>(), dataProvider.cashTokenBalances)

        val tokens = unspentOutput(1000, CashToken(musd, 100))
        whenever(storage.getUnspentOutputs()).thenReturn(listOf(tokens))
        var balance: Map<String, BalanceInfo>? = null
        // The provider starts to listen on another thread, so the first call can be too early
        repeat(10) {
            if (balance == null) {
                dataProvider.onTransactionsDelete(listOf())
                balance = balances.poll(1, TimeUnit.SECONDS)
            }
        }
        dataProvider.clear()

        assertEquals(mapOf(musd to BalanceInfo(100, 0, 0)), balance)
        assertEquals(0L, dataProvider.balance.spendable)
    }

    @Test
    fun testReplace() {
        val replacementBuilder = ReplacementTransactionBuilder(
            storage, TransactionSizeCalculator(), mock(), mock(), PluginManager(), unspentOutputProvider, publicKeyManager, mock(), LockTimeSetter(storage)
        )
        val input = TransactionInput(ByteArray(32), 0, sequence = 0)

        fun replace(unspentOutput: UnspentOutput): MutableTransaction {
            whenever(publicKeyManager.getPublicKeyByPath(any())).thenReturn(unspentOutput.publicKey)
            val metadata = TransactionMetadata(ByteArray(32)).apply {
                type = TransactionType.Outgoing
                fee = 200
            }
            whenever(storage.getFullTransactionInfo(any<ByteArray>())).thenReturn(
                FullTransactionInfo(null, Transaction(), listOf(InputWithPreviousOutput(input, unspentOutput.output)), listOf(), metadata)
            )
            return replacementBuilder.replacementTransaction("00".repeat(32), 1000, ReplacementType.SpeedUp).first
        }

        assertEquals(1, replace(unspentOutput(1000)).inputsToSign.size)
        assertThrows(ReplacementTransactionBuilder.BuildError.InvalidTransaction::class.java) { replace(unspentOutput(1000, CashToken(musd, 100))) }
    }

    @Test
    fun testTokenAwareAddress() {
        val address = converter.convert("bitcoincash:qr6m7j9njldwwzlg9v7v53unlr4jkmx6eylep8ekg2")

        assertEquals(false, address.tokenAware)
        assertEquals("bitcoincash:zr6m7j9njldwwzlg9v7v53unlr4jkmx6eycnjehshe", converter.tokenAware(address).stringValue)
        assertEquals("bitcoincash:zr6m7j9njldwwzlg9v7v53unlr4jkmx6eycnjehshe", converter.tokenAware(converter.tokenAware(address)).stringValue)
        assertEquals(true, converter.tokenAware(address).tokenAware)
        assertEquals(true, converter.convert("bitcoincash:zr6m7j9njldwwzlg9v7v53unlr4jkmx6eycnjehshe").tokenAware)
    }
}
