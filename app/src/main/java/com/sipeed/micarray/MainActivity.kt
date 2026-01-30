package com.sipeed.micarray

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MA-USB8"
        // MA-USB8 VID: 0x359F = 13727
        private const val TARGET_VENDOR_ID = 13727
        private const val ACTION_USB_PERMISSION = "com.sipeed.micarray.USB_PERMISSION"
    }

    private lateinit var usbManager: UsbManager
    private var usbDevice: UsbDevice? = null
    private var usbConnection: UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var endpointOut: UsbEndpoint? = null

    // UI States
    private val connectionStatus = mutableStateOf("Status: Disconnected")
    private val logText = mutableStateOf("Log:")
    
    // 使用单线程池处理后台发送任务
    private val executor = Executors.newSingleThreadExecutor()

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action
            if (ACTION_USB_PERMISSION == action) {
                synchronized(this) {
                    val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }

                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        device?.let {
                            if (it.vendorId == TARGET_VENDOR_ID) {
                                openDevice(it)
                            }
                        }
                    } else {
                        appendLog("权限被拒绝: ${device?.deviceName}")
                    }
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == action) {
                val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                
                device?.let {
                    if (it == usbDevice) {
                        closeConnection()
                        appendLog("设备已断开")
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        registerUsbReceiver()

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen()
                }
            }
        }
    }

    @Composable
    fun MainScreen() {
        val status by remember { connectionStatus }
        val log by remember { logText }
        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(scrollState)
        ) {
            Text(
                text = "MA-USB8 Controller",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            // Status Bar
            Text(
                text = status,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFEEEEEE), RoundedCornerShape(4.dp))
                    .padding(8.dp),
                color = Color.Black
            )
            
            Spacer(modifier = Modifier.height(16.dp))

            // Connect Button
            Button(
                onClick = { handleConnectClick() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Connect Device")
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Beamforming Controls
            Text(
                text = "Beamforming Control",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            BeamformingGrid()

            Spacer(modifier = Modifier.height(16.dp))

            // LED Controls
            Text(
                text = "LED Control",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { sendCommand("E") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("LED ON (E)")
                }
                Button(
                    onClick = { sendCommand("e") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("LED OFF (e)")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Log Window
            Text(
                text = "Log:",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .background(Color(0xFFE0E0E0), RoundedCornerShape(4.dp))
                    .border(1.dp, Color.Gray, RoundedCornerShape(4.dp))
                    .padding(8.dp)
            ) {
                 Text(
                    text = log,
                    fontSize = 12.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            }
        }
    }
    
    @Composable
    fun BeamformingGrid() {
        val commands = listOf(
            "0° (0)" to "0", "30° (1)" to "1", "60° (2)" to "2", "90° (3)" to "3",
            "180° (6)" to "6", "270° (9)" to "9", "300° (A)" to "A", "330° (B)" to "B"
        )
        
        // Simple manually implemented Grid for fixed 4 columns
        Column {
            for (i in commands.indices step 4) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (j in 0 until 4) {
                        if (i + j < commands.size) {
                            val (label, cmd) = commands[i + j]
                            Button(
                                onClick = { sendCommand(cmd) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(label, fontSize = 12.sp)
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter(ACTION_USB_PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
             registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
             registerReceiver(usbPermissionReceiver, filter)
        }
    }

    private fun handleConnectClick() {
        if (usbConnection != null) {
            appendLog("设备已连接")
            return
        }

        val deviceList = usbManager.deviceList
        val targetDevice = deviceList.values.find { it.vendorId == TARGET_VENDOR_ID }

        if (targetDevice == null) {
            appendLog("错误: 未检测到 MA-USB8 设备")
            Toast.makeText(this, "未找到设备", Toast.LENGTH_SHORT).show()
            return
        }

        usbDevice = targetDevice
        requestUsbPermission(targetDevice)
    }

    private fun requestUsbPermission(device: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE
        } else {
            0
        }
        val permissionIntent = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_USB_PERMISSION), flags
        )
        usbManager.requestPermission(device, permissionIntent)
        appendLog("正在申请权限...")
    }

    private fun openDevice(device: UsbDevice) {
        var targetInterface: UsbInterface? = null
        var targetEndpointOut: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            for (j in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(j)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    ep.direction == UsbConstants.USB_DIR_OUT
                ) {
                    targetInterface = iface
                    targetEndpointOut = ep
                    appendLog("在接口 $i 找到 Bulk OUT 端点")
                    break
                }
            }
            if (targetInterface != null) break
        }

        if (targetInterface == null) {
            appendLog("错误: 未找到合适的通信接口/端点")
            return
        }

        val connection = usbManager.openDevice(device)
        if (connection == null) {
            appendLog("错误: 无法打开设备连接")
            return
        }

        if (!connection.claimInterface(targetInterface, true)) {
            appendLog("错误: 无法占用接口")
            connection.close()
            return
        }

        usbConnection = connection
        usbInterface = targetInterface
        endpointOut = targetEndpointOut

        connectionStatus.value = "已连接: ${device.deviceName}"
        appendLog("设备连接成功！")
    }

    private fun sendCommand(command: String) {
        if (usbConnection == null || endpointOut == null) {
            appendLog("错误: 设备未连接")
            Toast.makeText(this, "设备未连接", Toast.LENGTH_SHORT).show()
            return
        }

        if (command.isEmpty()) return

        executor.execute {
            val bytes = command.toByteArray(StandardCharsets.US_ASCII)
            val result = usbConnection?.bulkTransfer(endpointOut, bytes, bytes.size, 1000) ?: -1

            runOnUiThread {
                if (result >= 0) {
                    appendLog("已发送: $command")
                } else {
                    appendLog("发送失败: $result")
                }
            }
        }
    }

    private fun closeConnection() {
        usbConnection?.let {
            usbInterface?.let { iface ->
                it.releaseInterface(iface)
            }
            it.close()
        }
        usbConnection = null
        endpointOut = null
        usbInterface = null
        usbDevice = null
        connectionStatus.value = "已断开"
    }

    private fun appendLog(msg: String) {
        Log.d(TAG, msg)
        logText.value += "\n$msg"
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(usbPermissionReceiver)
        closeConnection()
        executor.shutdown()
    }
}
