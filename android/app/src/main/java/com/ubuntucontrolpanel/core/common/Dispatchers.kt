package com.ubuntucontrolpanel.core.common

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class Dispatcher(val ucpDispatcher: UcpDispatchers)

enum class UcpDispatchers {
    IO,
    Default,
    Main
}
