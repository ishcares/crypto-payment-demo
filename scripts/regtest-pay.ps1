<#
.SYNOPSIS
    Plays the customer: pays a BTCPay invoice from a regtest wallet, then mines a block to confirm it.

.EXAMPLE
    .\scripts\regtest-pay.ps1 -InvoiceId <id>                    # pay exactly what is due, confirm it
    .\scripts\regtest-pay.ps1 -InvoiceId <id> -NoConfirm         # pay, but leave it unconfirmed
    .\scripts\regtest-pay.ps1 -InvoiceId <id> -AmountBtc 0.0001  # pay a different amount (under/over pay)
    .\scripts\regtest-pay.ps1 -MineOnly                          # just mine 1 block (confirms waiting payments)
#>
param(
    [string]$InvoiceId,
    [string]$AmountBtc,
    [switch]$NoConfirm,
    [switch]$MineOnly
)

$ErrorActionPreference = "Stop"

# Load the local BTCPay settings if this terminal hasn't yet.
$settings = Join-Path $PSScriptRoot "..\.btcpay-regtest.local.ps1"
if (-not $env:BTCPAY_API_KEY -and (Test-Path $settings)) { . $settings }

# The regtest node runs in Docker; the "customer" is a wallet inside it.
function Invoke-BitcoinCli {
    $out = & docker exec btcpay-bitcoind bitcoin-cli -regtest -rpcport=43782 `
        -rpcuser=regtest_rpc -rpcpassword=regtest_rpc_password @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw "bitcoin-cli $($args -join ' ') failed: $out" }
    return ($out -join "`n").Trim()
}

function Use-CustomerWallet {
    $loaded = Invoke-BitcoinCli listwallets | ConvertFrom-Json
    if ($loaded -notcontains "customer") {
        try { Invoke-BitcoinCli loadwallet customer | Out-Null }
        catch { Invoke-BitcoinCli createwallet customer | Out-Null }
    }
    # New coins can only be spent after 100 more blocks, so a fresh wallet gets 101 blocks.
    $balance = [decimal](Invoke-BitcoinCli -rpcwallet=customer getbalance)
    if ($balance -lt 1) {
        $addr = Invoke-BitcoinCli -rpcwallet=customer getnewaddress
        Invoke-BitcoinCli generatetoaddress 101 $addr | Out-Null
        Write-Host "Customer wallet funded by mining 101 regtest blocks."
    }
}

function New-Block {
    $addr = Invoke-BitcoinCli -rpcwallet=customer getnewaddress
    Invoke-BitcoinCli generatetoaddress 1 $addr | Out-Null
    Write-Host "Mined 1 block: the payment now has 1 confirmation."
}

Use-CustomerWallet
if ($MineOnly) { New-Block; return }
if (-not $InvoiceId) { throw "Give -InvoiceId (or -MineOnly)." }

# Ask BTCPay where to pay and how much is still due.
$headers = @{ Authorization = "token $env:BTCPAY_API_KEY" }
$methods = Invoke-RestMethod -Uri "$env:BTCPAY_URL/api/v1/invoices/$InvoiceId/payment-methods" -Headers $headers
$onchain = $methods | Where-Object { $_.paymentMethodId -eq "BTC-CHAIN" } | Select-Object -First 1
if (-not $onchain) { throw "Invoice $InvoiceId has no on-chain Bitcoin payment method." }

$amount = if ($AmountBtc) { $AmountBtc } else { $onchain.due }
$txid = Invoke-BitcoinCli -rpcwallet=customer sendtoaddress $onchain.destination $amount
Write-Host "Paid $amount BTC to $($onchain.destination)"
Write-Host "Transaction: $txid"

if (-not $NoConfirm) { New-Block }
