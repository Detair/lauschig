package io.wolftown.lauschig.ui.common

import io.wolftown.lauschig.TestViewModels
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.connection.ServerAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalNetworkViewModelTest {
    private val viewModels = TestViewModels()
    private val addresses = MutableStateFlow<ServerAddresses?>(ServerAddresses("http://192.168.1.5/".toHttpUrl(), null))
    private val connection = MutableStateFlow<ConnectionState>(ConnectionState.Offline)
    private val asked = MutableStateFlow(false)
    private var missing = true
    private var rechecks = 0

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun tearDown() { viewModels.clear(); Dispatchers.resetMain() }

    private fun TestScope.vm(): LocalNetworkViewModel {
        val vm = viewModels.own(LocalNetworkViewModel(addresses, connection, asked, { asked.value = true }, { missing }, { rechecks++ }))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.question.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.blocked.collect {} }
        return vm
    }

    @Test fun anAccountFromBefore_isAskedOnce_andTheConnectionIsCheckedAfterTheAnswer() = runTest {
        val vm = vm()
        assertTrue(vm.question.value)
        vm.answered()
        assertFalse(vm.question.value)
        assertTrue("still missing: the connection page says so", vm.blocked.value)
        assertEquals(1, rechecks)
    }

    @Test fun signedOut_orNotNeeded_asksNothing() = runTest {
        addresses.value = null
        val vm = vm()
        assertFalse(vm.question.value)
        missing = false
        addresses.value = ServerAddresses("http://192.168.1.5/".toHttpUrl(), null)
        assertFalse(vm.question.value)
    }

    @Test fun givenInTheSettings_theConnectionIsCheckedOnReturn() = runTest {
        asked.value = true
        val vm = vm()
        missing = false
        vm.onResumed()
        assertFalse(vm.blocked.value)
        assertEquals(1, rechecks)
        vm.onResumed()
        assertEquals("nothing was missing any more", 1, rechecks)
    }

    @Test fun aChangeOfTheConnection_looksAgain() = runTest {
        missing = false
        val vm = vm()
        assertFalse(vm.question.value)
        missing = true
        connection.value = ConnectionState.Online("https://abs.example.org/".toHttpUrl(), ConnectionState.Via.PUBLIC)
        assertTrue(vm.question.value)
    }
}
