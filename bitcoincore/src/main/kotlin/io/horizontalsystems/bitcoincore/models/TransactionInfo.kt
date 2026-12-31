package io.horizontalsystems.bitcoincore.models

import com.eclipsesource.json.Json
import com.eclipsesource.json.JsonArray
import com.eclipsesource.json.JsonObject
import io.horizontalsystems.bitcoincore.core.IPluginOutputData
import io.horizontalsystems.bitcoincore.extensions.hexToByteArray
import io.horizontalsystems.bitcoincore.extensions.toHexString

open class TransactionInfo {
    var uid: String = ""
    var transactionHash: String = ""
    var transactionIndex: Int = 0
    var inputs: List<TransactionInputInfo> = listOf()
    var outputs: List<TransactionOutputInfo> = listOf()
    var amount: Long = 0
    var type: TransactionType
    var fee: Long? = null
    var blockHeight: Int? = null
    var timestamp: Long = 0
    var status: TransactionStatus = TransactionStatus.NEW
    var conflictingTxHash: String? = null
    var rbfEnabled: Boolean = false

    val replaceable: Boolean
        get() = rbfEnabled && blockHeight == null && conflictingTxHash == null

    constructor(
        uid: String,
        transactionHash: String,
        transactionIndex: Int,
        inputs: List<TransactionInputInfo>,
        outputs: List<TransactionOutputInfo>,
        amount: Long,
        type: TransactionType,
        fee: Long?,
        blockHeight: Int?,
        timestamp: Long,
        status: TransactionStatus,
        conflictingTxHash: String? = null,
        rbfEnabled: Boolean = false
    ) {
        this.uid = uid
        this.transactionHash = transactionHash
        this.transactionIndex = transactionIndex
        this.inputs = inputs
        this.outputs = outputs
        this.amount = amount
        this.type = type
        this.fee = fee
        this.blockHeight = blockHeight
        this.timestamp = timestamp
        this.status = status
        this.conflictingTxHash = conflictingTxHash
        this.rbfEnabled = rbfEnabled
    }

    @Throws
    constructor(serialized: String) {
        val jsonObject = Json.parse(serialized).asObject()
        uid = jsonObject.get("uid").asString()
        transactionHash = jsonObject.get("transactionHash").asString()
        transactionIndex = jsonObject.get("transactionIndex").asInt()
        inputs = parseInputs(jsonObject.get("inputs").asArray())
        outputs = parseOutputs(jsonObject.get("outputs").asArray())
        amount = jsonObject.get("amount").asLong()
        type = TransactionType.fromValue(jsonObject.get("type").asInt()) ?: TransactionType.Incoming
        fee = jsonObject.get("fee")?.asLong()
        blockHeight = jsonObject.get("blockHeight")?.asInt()
        timestamp = jsonObject.get("timestamp").asLong()
        status = TransactionStatus.getByCode(jsonObject.get("status").asInt())
                ?: TransactionStatus.INVALID
        conflictingTxHash = jsonObject.get("conflictingTxHash")?.asString()
        rbfEnabled = jsonObject.get("rbfEnabled")?.asBoolean() ?: false
    }

    private fun parseInputs(jsonArray: JsonArray): List<TransactionInputInfo> {
        val inputs = mutableListOf<TransactionInputInfo>()

        for (inputJsonValue in jsonArray) {
            inputJsonValue.asObject().let {
                val input = TransactionInputInfo(
                        mine = it.get("mine").asBoolean(),
                        value = if (it.get("value")?.isNull == false) it.get("value")?.asLong() else null,
                        address = if (it.get("address")?.isNull == false) it.get("address")?.asString() else null,
                        cashToken = parseCashToken(it))

                inputs.add(input)
            }
        }
        return inputs
    }

    private fun parseOutputs(jsonArray: JsonArray): List<TransactionOutputInfo> {
        val outputs = mutableListOf<TransactionOutputInfo>()

        for (outputJsonValue in jsonArray) {
            outputJsonValue.asObject().let {
                val output = TransactionOutputInfo(
                        mine = it.get("mine").asBoolean(),
                        changeOutput = it.get("changeOutput").asBoolean(),
                        value = it.get("value").asLong(),
                        address = if (it.get("address")?.isNull == false) it.get("address")?.asString() else null,
                        memo = if (it.get("memo")?.isNull == false) it.get("memo")?.asString() else null,
                        pluginId = if (it.get("pluginId")?.isNull == false) it.get("pluginId")?.asString()?.toByte() else null,
                        pluginDataString = if (it.get("pluginDataString")?.isNull == false) it.get("pluginDataString")?.asString() else null,
                        cashToken = parseCashToken(it))

                outputs.add(output)
            }
        }
        return outputs
    }

    private fun parseCashToken(jsonObject: JsonObject): CashToken? {
        return jsonObject.get("cashToken")?.let { CashToken.parse(it.asString().hexToByteArray()) }
    }

    private fun outputsToJson(outputs: List<TransactionOutputInfo>): JsonArray {
        val jsonArray = JsonArray()
        outputs.forEach {
            val outputObj = JsonObject()
            outputObj.add("mine", it.mine)
            outputObj.add("changeOutput", it.changeOutput)
            outputObj.add("value", it.value)
            outputObj.add("address", it.address)
            outputObj.add("pluginId", it.pluginId?.toString())
            outputObj.add("pluginDataString", it.pluginDataString)
            outputObj.add("memo", it.memo)
            it.cashToken?.let { token -> outputObj.add("cashToken", token.serialize().toHexString()) }
            jsonArray.add(outputObj)
        }
        return jsonArray
    }

    private fun inputsToJson(inputs: List<TransactionInputInfo>): JsonArray {
        val jsonArray = JsonArray()
        inputs.forEach { input ->
            val inputObj = JsonObject()
            inputObj.add("mine", input.mine)
            input.value?.let { inputObj.add("value", it) }
            inputObj.add("address", input.address)
            input.cashToken?.let { token -> inputObj.add("cashToken", token.serialize().toHexString()) }
            jsonArray.add(inputObj)
        }
        return jsonArray
    }

    protected open fun asJsonObject(): JsonObject {
        val jsonObject = JsonObject()

        jsonObject.add("uid", uid)
        jsonObject.add("transactionHash", transactionHash)
        jsonObject.add("transactionIndex", transactionIndex)
        jsonObject.add("inputs", inputsToJson(inputs))
        jsonObject.add("outputs", outputsToJson(outputs))
        jsonObject.add("amount", amount)
        jsonObject.add("type", type.value)
        fee?.let { jsonObject.add("fee", it) }
        blockHeight?.let { jsonObject.add("blockHeight", it) }
        jsonObject.add("timestamp", timestamp)
        jsonObject.add("status", status.code)
        conflictingTxHash?.let { jsonObject.add("conflictingTxHash", it) }

        return jsonObject
    }

    fun serialize(): String {
        return asJsonObject().toString()
    }

}

enum class TransactionStatus(val code: Int) {
    NEW(Transaction.Status.NEW),
    RELAYED(Transaction.Status.RELAYED),
    INVALID(Transaction.Status.INVALID);

    companion object {
        private val values = values()

        fun getByCode(code: Int): TransactionStatus? = values.firstOrNull { it.code == code }
    }
}

data class TransactionInputInfo(
    val mine: Boolean,
    val value: Long? = null,
    val address: String? = null,
    val cashToken: CashToken? = null
)

data class TransactionOutputInfo(
    val mine: Boolean,
    val changeOutput: Boolean,
    val value: Long,
    val address: String? = null,
    val memo: String?,
    val pluginId: Byte? = null,
    val pluginData: IPluginOutputData? = null,
    internal val pluginDataString: String? = null,
    val cashToken: CashToken? = null,
)

data class BlockInfo(
        val headerHash: String,
        val height: Int,
        val timestamp: Long
)

data class BalanceInfo(val spendable: Long, val unspendableTimeLocked: Long, val unspendableNotRelayed: Long)
