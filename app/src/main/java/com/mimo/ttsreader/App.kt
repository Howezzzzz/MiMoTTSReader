package com.mimo.ttsreader

import android.app.Application

// 开机自启由 BootReceiver 负责，避免进程启动时与它重复 startForegroundService
class App : Application()
