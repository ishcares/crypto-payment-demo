<#
.SYNOPSIS
    End-to-end demo against a real BTCPay Server on regtest:
    order -> invoice -> customer pays -> block confirms it -> signed webhook -> order PAID.

.DESCRIPTION
    Needs: the app running (.\mvnw.cmd spring-boot:run, with .btcpay-regtest.local.ps1 loaded)
    and BTCPay running (docker compose -f docker-compose.btcpay.yml up -d, set up once with
    .\scripts\btcpay-setup.ps1).

.EXAMPLE
    .\scripts\demo.ps1
    .\scripts\demo.ps1 -Pause      # stop between steps (for a screen recording)
#>
param(
    [string]$AppUrl = "http://localhost:8090",
    [string]$Product = "Pro plan - 1 year",
    [decimal]$Amount = 49.99,
    [string]$Currency = "USD",
    [switch]$Pause
)

$ErrorActionPreference = "Stop"

function Show-Step([string]$text) {
    Write-Host ""
    Write-Host "== $text" -ForegroundColor Cyan
    if ($Pause) { Read-Host "   (press Enter)" | Out-Null }
}

Show-Step "1. A customer places an order"
$body = @{ productName = $Product; amount = $Amount; currency = $Currency } | ConvertTo-Json
$order = Invoke-RestMethod -Method Post -Uri "$AppUrl/api/orders" -ContentType "application/json" -Body $body
Write-Host "   order $($order.id): $($order.productName), $($order.amount) $($order.currency), status $($order.status)"

Show-Step "2. The customer clicks Pay: the app asks BTCPay for an invoice"
$pay = Invoke-RestMethod -Method Post -Uri "$AppUrl/api/orders/$($order.id)/payment"
Write-Host "   invoice $($pay.invoiceId), status $($pay.status), expires $($pay.expiresAt)"
Write-Host "   checkout page: $($pay.checkoutLink)"

Show-Step "3. The customer pays in Bitcoin (regtest) and a block confirms it"
& (Join-Path $PSScriptRoot "regtest-pay.ps1") -InvoiceId $pay.invoiceId

Show-Step "4. BTCPay sends a signed webhook; the app checks it, asks BTCPay, marks the order paid"
$status = $order.status
foreach ($i in 1..30) {
    Start-Sleep -Seconds 1
    $status = (Invoke-RestMethod "$AppUrl/api/orders/$($order.id)").status
    if ($status -ne "PENDING") { break }
}
if ($status -eq "PAID") {
    Write-Host "   order $($order.id) is PAID" -ForegroundColor Green
} else {
    Write-Host "   order is still $status after 30 s: check the app log and BTCPay's webhook deliveries" -ForegroundColor Red
    exit 1
}
