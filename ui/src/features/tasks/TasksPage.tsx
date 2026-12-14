import { StatePanel } from '@/components/shared/StatePanel'

export function TasksPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Tasks</h1>
      <StatePanel
        variant="empty"
        title="No task is running"
        description="Start a task from the Editor to see running tasks and history here."
      />
    </div>
  )
}

export function TaskDetailPage({ taskId }: { taskId: string }) {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Task {taskId}</h1>
      <StatePanel
        variant="empty"
        title="Task detail"
        description="Live request counts and content-stream metrics for this task."
      />
    </div>
  )
}
