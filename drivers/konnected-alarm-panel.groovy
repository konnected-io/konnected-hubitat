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
        name: 'Konnected Alarm Panel',
        namespace: 'konnected',
        author: 'Konnected Inc.',
        singleThreaded: true,
        importUrl: 'https://github.com/konnected-io/konnected-hubitat/blob/master/drivers/konnected-alarm-panel.groovy'
    ){
        capability 'Refresh'
        capability 'Initialize'
        capability 'SignalStrength'

        attribute 'esphomeVersion', 'string'
        attribute 'networkStatus', 'enum', [ 'connecting', 'online', 'offline' ]
        attribute 'uptime', 'number'

        command 'mergeDuplicates', [[
            name: 'Only this entity (blank = all)',
            type: 'STRING',
            description: 'Deletes the NEWER copy of each device duplicated by the 2026.12.0 firmware update and keeps the original. Do not use if you already moved your apps to the new copies.'
        ]]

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

        input name: 'logTextEnable',
            type: 'bool',
            title: 'Enable descriptionText logging',
            required: false,
            defaultValue: false
    }

}

import java.math.RoundingMode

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

public void uninstalled() {
    closeSocket('driver uninstalled') // make sure the socket is closed when uninstalling
    log.info "${device} driver uninstalled"
}

public void refresh() {
    log.info "${device} refresh"
    state.clear()
    state.requireRefresh = true
    espHomeDeviceInfoRequest()
}

public void componentOn(cd) {
    if (logTextEnable) { log.info "${cd.displayName} switch on" }
    Long key = cd.deviceNetworkId.split('-')[1] as Long
    espHomeSwitchCommand(key: key, state: 1)
}

public void componentOff(cd) {
    if (logTextEnable) { log.info "${cd.displayName} switch off" }
    Long key = cd.deviceNetworkId.split('-')[1] as Long
    espHomeSwitchCommand(key: key, state: 0)
}

public void componentRefresh(cd) {
    // not implemented
}

public void componentPush(cd) {
    if (logTextEnable) { log.info "${cd.displayName} pushed" }
    Long key = cd.deviceNetworkId.split('-')[1] as Long
    espHomeButtonCommand(key: key)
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
        device.label = "Alarm Panel " + message.macAddress.replaceAll(':','').toLowerCase().substring(6)
    }
}

private void doParseEntity(Map message) {
    def deviceType
    // identifies the entity across firmware updates; message.key does not
    String entityId = message.name ? "${message.platform}-${message.name}" as String : null

    // Add binary sensors as child devices
    if (message.platform == 'binary') {
        
        switch (message.deviceClass) {
          case 'motion':
            deviceType = "Motion Sensor"
            break
          case 'smoke':
            deviceType = "Smoke Detector"
            break
          case 'carbon_monoxide':
            deviceType = "Carbon Monoxide Detector"
            break
          case 'moisture':
            deviceType = "Water Sensor"
            break
          case 'sound':
            deviceType = "Sound Sensor"
            break
          default:
            deviceType = "Contact Sensor"
        }
        getOrCreateDevice(message.key as Long, deviceType, message.name, entityId)
        return
    }

    if (message.platform == 'sensor') {
        if (message.deviceClass == 'signal_strength' && message.unitOfMeasurement == 'dBm') {
            state.signalStrengthKey = message.key
        }
        if (message.objectId == "uptime") {
            state.uptimeKey = message.key as Long
        }
        if (message.deviceClass == 'temperature') {
            deviceType = 'Temperature Sensor'
            unit = message.unitOfMeasurement
        }
        if (message.deviceClass == 'humidity') {
            deviceType = 'Humidity Sensor'
            unit = message.unitOfMeasurement
        }
        if (deviceType) {
            cd = getOrCreateDevice(message.key as Long, deviceType, message.name, entityId)
            if (unit) { state["unit-${message.key}"] = unit }
        }   
        return
    }

    if (message.platform == 'switch') {
        getOrCreateDevice(message.key as Long, "Switch", message.name, entityId)
        return
    }

    if (message.platform == 'button') {
        getOrCreateDevice(message.key as Long, "Konnected Button Trigger", message.name, entityId)
        return
    }

}

private void doParseState(Map message) {
  if (!message.key) { return }

  // update the state of a child device that matches the key
  def childDevice = getChildDevice("${device.id}-${message.key}")
  if (childDevice) {

    String value, type, unit, description
    for (attr in childDevice.getSupportedAttributes()*.name) {
        switch (attr) {            
            case 'contact':
                if (!message.hasState) { return }
                value = message.state ? 'open' : 'closed'
                description = 'Contact'
                break
            case 'motion':
                if (!message.hasState) { return }
                value = message.state ? 'active' : 'inactive'
                description = 'Motion'
                break
            case 'smoke':
                if (!message.hasState) { return }
                value = message.state ? 'detected' : 'clear'
                description = 'Smoke'
                break
            case 'carbonMonoxide':
                if (!message.hasState) { return }
                value = message.state ? 'detected' : 'clear'
                description = 'Carbon Monoxide'
                break
            case 'sound':
                if (!message.hasState) { return }
                value = message.state ? 'detected' : 'not detected'
                description = 'Sound'
                break
            case 'switch':
                value = message.state ? 'on' : 'off'
                description = 'Switch'
                break
            case 'water':
                if (!message.hasState) { return }
                value = message.state ? 'wet' : 'dry'
                description = 'Moisture'
                break
            case 'temperature':
                value = message.state.setScale(1, RoundingMode.HALF_UP);
                description = 'Temperature'
                unit = state["unit-${message.key}"]
                break
            case 'humidity':
                value = message.state.setScale(1, RoundingMode.HALF_UP);
                description = 'Humidity'
                unit = state["unit-${message.key}"]
                break
            default:
                continue  // ignore attributes we don’t handle
        }
        if (value) { 
            sendDeviceEvent(attr, value, type, unit, description, childDevice, attr)
            break // Once we’ve found and handled one attribute, stop looping
        }
    }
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

  if (state.uptimeKey as Long == message.key) {
      int value = message.state as int
      sendDeviceEvent("uptime", value, type, 's', "Uptime")
      return
  }

}

// child device management
private void sendDeviceEvent(name, value, type, unit, description, child = null, childEventName = null, isStateChange = null) {
    String descriptionText = "${description} is ${value}"
    if (unit) { descriptionText = descriptionText + unit }
    if (type) { descriptionText = descriptionText + " (${type})" }

    def event = [name: name, value: value, type: type, unit: unit, descriptionText: descriptionText]
    if (isStateChange) {
        event.isStateChange = true
    }
    if (!child && (isStateChange || device.currentValue(name) != value)) {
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

private DeviceWrapper getOrCreateDevice(key, deviceType, label = null, String entityId = null) {
    if (key == null) {
        return null
    }
    String dni = "${device.id}-${key}" as String
    String childDeviceType
    String childDeviceNamespace
    def d = getChildDevice(dni) ?: adoptRekeyedChild(dni, label as String, entityId)
    if (!d) {
        if (deviceType.startsWith('Konnected')) {
            childDeviceType = deviceType
            childDeviceNamespace = 'konnected'
        } else {
            childDeviceType = "Generic Component ${deviceType}"
            childDeviceNamespace = 'hubitat'
        } 
        d = addChildDevice(childDeviceNamespace, childDeviceType, dni)
        d.name = label?:deviceType
        d.label = label?:deviceType
    }
    if (entityId && d.getDataValue('entityId') != entityId) {
        d.updateDataValue('entityId', entityId)
    }
    return d
}

// The child DNI is "<panel id>-<entity key>", but ESPHome entity keys are only stable for a
// session: 2026.12 changed them from fnv1(object_id) to fnv1(name) (esphome/esphome#23400).
// When an entity shows up under an unknown key, find its existing child and move that child to
// the new key instead of adding a second one. The Hubitat device id stays the same, so apps,
// dashboards and HomeKit keep working.
private DeviceWrapper adoptRekeyedChild(String dni, String name, String entityId) {
    String matchedBy = 'entity id'
    def child = entityId ? getChildDevices().find { it.getDataValue('entityId') == entityId } : null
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

// Cleanup for panels that were updated to 2026.12 firmware before this driver could handle it:
// delete the newer duplicate and move the original child to the new key. Only acts when both
// DNIs match the two known keys of the same entity name.
public void mergeDuplicates(String only = null) {
    int merged = 0
    for (duplicate in getChildDevices().collect()) {
        String name = duplicate.name
        if (!name || (only && !only.trim().equalsIgnoreCase(name))) { continue }
        String newDni = "${device.id}-${fnv1(name)}" as String
        String oldDni = "${device.id}-${fnv1(deriveObjectId(name))}" as String
        if (newDni == oldDni || duplicate.deviceNetworkId != newDni) { continue }
        def original = getChildDevice(oldDni)
        if (!original) { continue }
        log.info "${device} merging ${name}: deleting duplicate device ${duplicate.id}, keeping device ${original.id}"
        deleteChildDevice(newDni)
        original.deviceNetworkId = newDni
        merged++
    }
    log.info "${device} merged ${merged} duplicate(s)"
    if (merged) { refresh() } // list entities again and bring the originals up to date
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

#include esphome.espHomeApiHelper
