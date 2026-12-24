const TOPIC_NAME = /^[A-Za-z0-9][A-Za-z0-9_.-]{0,199}$/

/** Whether a name can be the name of a topic, so that a mistyped one is told before a request is sent. */
export function isValidTopicName(topic: string): boolean {
  return TOPIC_NAME.test(topic)
}
