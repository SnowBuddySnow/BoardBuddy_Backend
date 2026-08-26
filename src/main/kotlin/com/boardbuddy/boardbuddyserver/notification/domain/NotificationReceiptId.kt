package com.boardbuddy.boardbuddyserver.notification.domain

import java.io.Serializable

data class NotificationReceiptId(
    var notification: Long? = null,
    var account: Long? = null
) : Serializable
