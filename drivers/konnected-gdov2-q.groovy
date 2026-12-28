/**
 *  MIT License
 *  Copyright 2024 Konnected Inc (help@konnected.io)
 *
 *  Adatped from: https://github.com/bradsjm/hubitat-public/blob/main/ESPHome/ESPHome-ratGDO.groovy
 *  Copyright 2022 Jonathan Bradshaw (jb@nrgup.net)
 *
 *  Permission is hereby granted, free of charge, to any person obtaining a copy
 *  of this software and associated documentation files (the "Software"), to deal
 *  in the Software without restriction, including without limitation the rights
 *  to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 *  copies of the Software, and to permit persons to whom the Software is
 *  furnished to do so, subject to the following conditions:
 *
 *  The above copyright notice and this permission notice shall be included in all
 *  copies or substantial portions of the Software.
 *
 *  THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 *  IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 *  FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 *  AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 *  LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 *  OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 *  SOFTWARE.
 */
import com.hubitat.app.DeviceWrapper

metadata {
    definition(
        name: 'Konnected Garage Door GDOv2-Q',
        namespace: 'konnected',
        author: 'Konnected Inc.',
        singleThreaded: true,
        importUrl: 'https://github.com/konnected-io/konnected-hubitat/blob/master/drivers/konnected-gdov2-q.groovy'
    ) 
    {

        capability 'Actuator'
        capability 'Sensor'
        capability 'Refresh'
        capability 'Initialize'
        capability 'SignalStrength'
        capability 'DoorControl'
        capability 'GarageDoorControl'
        capability 'ContactSensor'
        capability 'Switch'
        capability 'Lock'
        capability 'MotionSensor'

        attribute 'learn', 'enum', [ 'on', 'off' ]
        attribute 'motor', 'enum', [ 'idle', 'running' ]
        attribute 'networkStatus', 'enum', [ 'connecting', 'online', 'offline' ]
        attribute 'obstruction', 'enum', [ 'present', 'not present' ]
        attribute 'uptime', 'number'
        attribute 'openings', 'number'
        attribute 'position', 'number'
        attribute 'openingDuration', 'number'
        attribute 'closingDuration', 'number'
        attribute 'esphomeVersion', 'string'
        attribute 'securityPlusProtocol', 'string'
        
        command 'setPosition', [
            [ name: 'Position*', type: 'NUMBER', description: 'Numerical position 0 (fully closed) to 100 (fully open)' ]
        ]
        command 'learnOn'
        command 'learnOff'
        command 'restart'
        command 'stop'
        command 'preCloseWarning'
    }

    preferences {
        input name: 'ipAddress',    // required setting for API library
                type: 'text',
                title: 'Device IP Address',
                required: true

        input name: 'logEnable',    // if enabled the library will log debug details
                type: 'bool',
                title: 'Enable Debug Logging',
                required: false,
                defaultValue: false

        input name: 'childrenEnable',
            type: 'bool',
            title: "<b>Enable Child Devices?</b>",
            defaultValue: false,
            required: false        

        input name: 'logTextEnable',
              type: 'bool',
              title: 'Enable descriptionText logging',
              required: false,
              defaultValue: false
    }
}

public void initialize() {
    // API library command to open socket to device, it will automatically reconnect if needed
    openSocket()

    if (logEnable) {
        runIn(1800, 'logsOff')
    }
}

public void installed() {
    log.info "${device} driver installed"
}

public void logsOff() {
    espHomeSubscribeLogs(LOG_LEVEL_INFO, false) // disable device logging
    device.updateSetting('logEnable', false)
    log.info "${device} debug logging disabled"
}

public void updated() {
    if( !settings.childrenEnable ){
        getChildDevices().each{
            log.info "Children disabled, deleting ${ it.deviceNetworkId }"
            deleteChildDevice( it.deviceNetworkId )
        }
    }
    log.info "${device} driver configuration updated"
    initialize()
}

public void uninstalled() {
    closeSocket('driver uninstalled') // make sure the socket is closed when uninstalling
    log.info "${device} driver uninstalled"
}

// the parse method is invoked by the API library when messages are received
public void parse(Map message) {
    if (logEnable) { log.debug "ESPHome received: ${message}" }

    switch (message.type) {
        case 'device':
            doParseDevice(message)
            break

        case 'entity':
            doParseEntity(message)
            break

        case 'state':
            doParseState(message)
            break
    }
}

private void doParseDevice(Map message) {
    if (!device.label && message.macAddress) {
        device.label = "GDO blaQ " + message.macAddress.replaceAll(':','').toLowerCase().substring(6)
    }
}

private void doParseEntity(Map message) {
    if (message.platform == 'cover') {
        if (message.objectId == "garage_door") {
            state.doorKey = message.key as Long
        }
        return
    }
    if (message.platform == 'binary') {
        if (message.objectId == "motion") {
            state.motionKey = message.key as Long
            getMotionDevice(message.key, message)
        }
        if (message.objectId == "obstruction") {
            state.obstructionKey = message.key as Long
            getObstructionDevice(message.key, message)
        }
        // firmware renamed this entity from "Button" to "Wall Button"
        if (message.objectId in ["button", "wall_button"]) {
            state.buttonKey = message.key as Long
            getButtonDevice(message.key, message)
        }
        if (message.objectId == "motor") {
            state.motorKey = message.key as Long
        }
        return
    }

    if (message.platform == 'light') {
        if (message.objectId == "garage_light") {
            state.lightKey = message.key as Long
            getLightDevice(message.key, message)
        }
        return
    }

    if (message.platform == 'switch') {
        if (message.objectId == "learn") {
            state.learnKey = message.key as Long
            getLearnDevice(message.key, message)
        }
        return
    }

    if (message.platform == 'lock') {
        if (message.objectId == "lock") {
            state.lockKey = message.key as Long
            getLockDevice(message.key, message)
        }
        return
    }

    if (message.platform == 'sensor') {
        if (message.objectId == "garage_openings") {
            state.openingsKey = message.key as Long
        }
        if (message.deviceClass == 'signal_strength' && message.unitOfMeasurement == 'dBm') {
            state.signalStrengthKey = message.key
        }
        if (message.objectId == "uptime") {
            state.uptimeKey = message.key as Long
        }
        return
    }

    if (message.platform == 'number') {
        if (message.objectId == 'opening_duration') {
            state.openingDurationKey = message.key
        }
        if (message.objectId == 'closing_duration') {
            state.closingDurationKey = message.key
        }
        return
    }

    if (message.platform == 'select') {
        if (message.objectId == 'security__protocol') {
            state.securityPlusProtocolKey = message.key
        }
        return
    }

    if (message.platform == 'text') {
        if (message.objectId == 'esphome_version') {
            state.esphomeVersionKey = message.key
        }
        return
    }

    if (message.platform == 'button') {
        if (message.objectId == "restart") {
            state.restartKey = message.key
        }
        if (message.objectId == "pre-close_warning") {
            state.preCloseWarningKey = message.key
        }
        return
    }
}

private void doParseState(Map message) {
    // connection status messages have no key, and null would match any entity key not learned yet
    if (message.key == null) { return }
    String type = message.isDigital ? 'digital' : 'physical'
    // Check if the entity key matches the message entity key received to update device state
    if (state.doorKey as Long == message.key) {
        if (message.position == null) {
            return
        }
        String value
        String contact
        switch (message.currentOperation) {
            case COVER_OPERATION_IDLE:
                value = message.position > 0 ? 'open' : 'closed'
                contact = value
            break
            case COVER_OPERATION_IS_OPENING:
                value = 'opening'
            break
            case COVER_OPERATION_IS_CLOSING:
                value = 'closing'
            break
        }
        sendDeviceEvent("door", value, type, "Door")
        sendDeviceEvent("contact", contact, type, "Contact")
        int position = Math.round(message.position * 100) as int
        sendDeviceEvent("position", position, type, "Position")
        return
    }

    if (state.motionKey as Long == message.key) {
        String value = message.state ? "active" : "inactive"
        sendDeviceEvent("motion", value, type, "Motion", getMotionDevice(message.key))
        return
    }

    if (state.obstructionKey as Long == message.key) {
        String value = message.state ? "present" : "not present"
        sendDeviceEvent("obstruction", value, type, "Obstruction", getObstructionDevice(message.key), "presence")
        return
    }

    if (state.motorKey as Long == message.key) {
        String value = message.state ? "running" : "idle"
        sendDeviceEvent("motor", value, type, "Motor")
        return
    }

    if (state.learnKey as Long == message.key) {
        String value = message.state ? "on" : "off"
        sendDeviceEvent("learn", value, type, "Learn", getLearnDevice(message.key), "switch")
        return
    }

    if (state.lightKey as Long == message.key) {
        String value = message.state ? "on" : "off"
        sendDeviceEvent("switch", value, type, "Light", getLightDevice(message.key))
        return
    }

    if (state.lockKey as Long == message.key) {
        String value = message.state == 1 ? "locked" : "unlocked"
        sendDeviceEvent("lock", value, type, "Lock", getLockDevice(message.key))
        return
    }

    if (state.openingsKey as Long == message.key) {
        int value = message.state as int
        sendDeviceEvent("openings", value, type, "Openings")
        return
    }

    if (state.uptimeKey as Long == message.key) {
        int value = message.state as int
        sendDeviceEvent("uptime", value, type, "Uptime")
        return
    }

    if (state.esphomeVersionKey as Long == message.key) {
        sendDeviceEvent("esphomeVersion", message.state, type, "ESPHome Version")
        return
    }

    if (state.securityPlusProtocolKey as Long == message.key) {
        sendDeviceEvent("securityPlusProtocol", message.state, type, "Security+ Protocol")
        return
    }

    if (state.openingDurationKey as Long == message.key) {
        sendDeviceEvent("openingDuration", message.state, type, "Opening duration")
        return
    }

    if (state.openingDurationKey as Long == message.key) {
        int value = message.state as int
        sendDeviceEvent("openingDuration", value, type, "Opening duration")
        return
    }

    if (state.closingDurationKey as Long == message.key) {
        int value = message.state as int
        sendDeviceEvent("closingDuration", value, type, "Closing duration")
        return
    }

    if (state.buttonKey as Long == message.key && message.hasState) {
        if (message.state) {
            sendDeviceEvent("pushed", 1, type, "Button", getButtonDevice(message.key), null, true)
        }
        return
    }

    if (state.signalStrengthKey as Long == message.key && message.hasState) {
        Integer rssi = Math.round(message.state as Float)
        String unit = "dBm"
        if (device.currentValue("rssi") != rssi) {
            descriptionText = "${device} rssi is ${rssi}"
            sendEvent(name: "rssi", value: rssi, unit: unit, type: type, descriptionText: descriptionText)
            if (logTextEnable) { log.info descriptionText }
        }
        return
    }
}

// child device management
private void sendDeviceEvent(name, value, type, description, child = null, childEventName = null, isStateChange = null) {
    String descriptionText = "${description} is ${value} (${type})"
    def event = [name: name, value: value, type: type, descriptionText: descriptionText]
    if (isStateChange) {
        event.isStateChange = true
    }
    if (isStateChange || device.currentValue(name) != value) {
        if (logTextEnable) { log.info descriptionText }
        sendEvent(event)
    }
    if (child) {
        if (isStateChange || child.currentValue(name) != value) {
            if (childEventName) {
                event.name = childEventName
            }
            child.parse([event])
        }
    }

}

private DeviceWrapper getOrCreateDevice(key, deviceType, label = null, Map entity = null) {
    if (key == null || !settings.childrenEnable) {
        return null
    }
    String dni = "${device.id}-${key}" as String
    // identifies the entity across firmware updates; the key does not
    String entityId = entity?.name ? "${entity.platform}-${entity.name}" as String : null
    def d = getChildDevice(dni) ?: adoptRekeyedChild(dni, entity?.name as String, entityId)
    if (!d) {
        d = addChildDevice(
            "hubitat",
            "Generic Component ${deviceType}",
            dni                            
        )
        d.name = "${device.label} ${label?:deviceType}"
        d.label = "${device.label} ${label?:deviceType}"
    }
    if (entityId && d.getDataValue('entityId') != entityId) {
        d.updateDataValue('entityId', entityId)
    }
    return d
}

// The child DNI is "<device id>-<entity key>", but ESPHome entity keys are only stable for a
// session: 2026.12 changed them from fnv1(object_id) to fnv1(name) (esphome/esphome#23400).
// When an entity shows up under an unknown key, find its existing child and move that child to
// the new key instead of adding a second one. The Hubitat device id stays the same, so apps,
// dashboards and HomeKit keep working.
private DeviceWrapper adoptRekeyedChild(String dni, String name, String entityId) {
    String matchedBy = 'entity id'
    // search a copy: the hub may still be adding a new child to the live list, and looping over that
    // throws ConcurrentModificationException, which ends discovery early
    List children = new ArrayList(getChildDevices())
    def child = entityId ? children.find { it.getDataValue('entityId') == entityId } : null
    if (!child && name) {
        // children created before entityId was saved: try the key formulas ESPHome has used
        matchedBy = 'previous key'
        child = [fnv1(deriveObjectId(name)), fnv1(name)]
            .collect { getChildDevice("${device.id}-${it}" as String) }
            .find { it && !it.getDataValue('entityId') }
    }
    if (!child) { return null }
    log.info "${device} entity key changed for ${child.displayName} (matched by ${matchedBy}): ${child.deviceNetworkId} -> ${dni}"
    child.deviceNetworkId = dni
    return child
}

// 32-bit FNV-1, the hash ESPHome uses for entity keys
private static Long fnv1(String text) {
    long hash = 2166136261L
    for (byte b in text.getBytes('UTF-8')) {
        hash = (hash * 16777619L) & 0xFFFFFFFFL
        hash = hash ^ (b & 0xFF)
    }
    return hash
}

private DeviceWrapper getMotionDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Motion Sensor", null, entity)
}

private DeviceWrapper getButtonDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Button Controller", "Button", entity)
}

private DeviceWrapper getLearnDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Switch", "Learn", entity)
}

private DeviceWrapper getLightDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Switch", "Light", entity)
}

private DeviceWrapper getLockDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Lock", null, entity)
}

private DeviceWrapper getObstructionDevice(key, Map entity = null) {
    return getOrCreateDevice(key, "Presence Sensor", "Obstruction", entity)
}

// driver commands
public void open() {
    if (state.doorKey) {
        // API library cover command, entity key for the cover is required
        if (logTextEnable) { log.info "${device} open" }
        espHomeCoverCommand(key: state.doorKey as Long, position: 1.0)
    }
}

public void close() {
    if (state.doorKey) {
        if (logTextEnable) { log.info "${device} close" }
        espHomeCoverCommand(key: state.doorKey as Long, position: 0.0)
    }
}

public void stop() {
    if (state.doorKey) {
        if (logTextEnable) { log.info "${device} stop" }
        espHomeCoverCommand(key: state.doorKey as Long, stop: 1)
    }
}

public void setPosition(BigDecimal pos) {
    if (state.doorKey) {
        if (logTextEnable) { log.info "${device} set position ${pos}" }
        espHomeCoverCommand(key: state.doorKey as Long, position: pos / 100)
    }
}

public void playSound() {
    if (state.playSoundKey) {
        if (logTextEnable) { log.info "${device} play sound" }
        espHomeButtonCommand(key: state.playSoundKey as Long)
    }
}

public void preCloseWarning() {
    if (state.preCloseWarningKey) {
        if (logTextEnable) { log.info "${device} pre-close warning" }
        espHomeButtonCommand(key: state.preCloseWarningKey as Long)
    }
}

// TODO: Toggle
// public void toggle() {
//     if (state.doorKey) {
//         if (logTextEnable) { log.info "${device} toggle" }
//         espHomeCoverCommand(key: state.doorKey as Long, toggle: 1)
//     }
// }

public void on() {
    if (state.lightKey) {
        if (logTextEnable) { log.info "${device} on" }
        espHomeLightCommand(key: state.lightKey as Long, state: true)
    }
}

public void off() {
    if (state.lightKey) {
        if (logTextEnable) { log.info "${device} off" }
        espHomeLightCommand(key: state.lightKey as Long, state: false)
    }
}

public void lock() {
    if (state.lockKey) {           
        if (logTextEnable) { log.info "${device} locked" }
        espHomeLockCommand(key: state.lockKey as Long, lockCommand: LOCK_LOCK)
    }
}

public void unlock() {
    if (state.lockKey) {
        if (logTextEnable) { log.info "${device} unlocked" }
        espHomeLockCommand(key: state.lockKey as Long, lockCommand: LOCK_UNLOCK)
    }
}

public void learnOn() {
    if (logTextEnable) { log.info "${device} learn on" }
    espHomeSwitchCommand(key: state.learnKey as Long, state: true)
}

public void learnOff() {
    if (logTextEnable) { log.info "${device} learn off" }
    espHomeSwitchCommand(key: state.learnKey as Long, state: false)
}

public void refresh() {
    log.info "${device} refresh"
    state.clear()
    state.requireRefresh = true
    espHomeDeviceInfoRequest()
}

public void restart() {
    if (state.restartKey) {
        log.info "${device} restart"
        espHomeButtonCommand(key: state.restartKey as Long)
    }
}

// child component commands
public void componentOn(DeviceWrapper dw) {
    Long key = dw.getDeviceNetworkId().minus("${device.id}-") as Long
    if (state.lightKey as Long == key) {
        on()
    }
    if (state.learnKey as Long == key) {
        learnOn()
    }
}

public void componentOff(DeviceWrapper dw) {
    Long key = dw.getDeviceNetworkId().minus("${device.id}-") as Long
    if (state.lightKey as Long == key) {
        off()
    }
    if (state.learnKey as Long == key) {
        learnOff()
    }
}

public void componentLock(DeviceWrapper dw) {
    Long key = dw.getDeviceNetworkId().minus("${device.id}-") as Long
    if (state.lockKey as Long == key) {
        lock()
    }
}

public void componentUnlock(DeviceWrapper dw) {
    Long key = dw.getDeviceNetworkId().minus("${device.id}-") as Long
    if (state.lockKey as Long == key) {
        unlock()
    }
}

public void componentRefresh(DeviceWrapper dw) {
    refresh()
}

// Put this line at the end of the driver to include the ESPHome API library helper
#include esphome.espHomeApiHelper