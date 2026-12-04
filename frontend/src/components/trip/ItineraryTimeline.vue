<template>
  <div class="day-block">
    <div v-if="day.weather_info" class="day-weather">
      <span>{{ day.weather_info.icon }} {{ day.weather_info.weather }}</span>
      <span>{{ day.weather_info.temp_low }}°C ~ {{ day.weather_info.temp_high }}°C</span>
      <span v-if="day.weather_info.wind">风力 {{ day.weather_info.wind }}</span>
    </div>

    <a-timeline v-if="day.spots.length" class="spot-timeline">
      <a-timeline-item
        v-for="(spot, index) in day.spots"
        :key="spot.id"
        :color="spotColor(index)"
      >
        <div class="spot-item">
          <div class="spot-top">
            <span class="spot-time">{{ spot.start_time || '—' }} - {{ spot.end_time || '—' }}</span>
            <a-tag size="small" color="arcoblue">{{ spot.category || '景点' }}</a-tag>
            <span v-if="spot.rating" class="spot-rating">⭐ {{ spot.rating }}</span>
          </div>
          <div class="spot-name">{{ spot.name }}</div>
          <div class="spot-meta">
            <span v-if="spot.address"><icon-location /> {{ spot.address }}</span>
            <span>游览约 {{ spot.duration_minutes }} 分钟</span>
            <span v-if="spot.estimated_cost">门票 ¥{{ spot.estimated_cost }}</span>
            <span v-else>门票 免费</span>
          </div>
          <div v-if="spot.notes" class="spot-notes">{{ spot.notes }}</div>
          <div v-if="spot.transport_to_next" class="transport-info">
            <icon-car /> 前往下一站：{{ spot.transport_to_next }}
          </div>
        </div>
      </a-timeline-item>
    </a-timeline>

    <div v-else class="day-empty">
      <icon-coffee />
      <span>这一天空出来了，可以安排自由活动或让 Agent 再补充景点。</span>
    </div>

    <div v-if="day.summary" class="day-summary">
      <strong>今日小结</strong>
      <p>{{ day.summary }}</p>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { ItineraryDay } from '@/types'

defineProps<{ day: ItineraryDay }>()

const palette = ['#165dff', '#00b42a', '#ff7d00', '#722ed1', '#14c9c9', '#f53f3f']

function spotColor(index: number) {
  return palette[index % palette.length]
}
</script>

<style scoped>
.day-block {
  padding-top: 4px;
}

.day-weather {
  display: flex;
  gap: 18px;
  font-size: 13px;
  color: #4e5969;
  background: #f7f9fc;
  border-radius: 10px;
  padding: 10px 14px;
  margin-bottom: 18px;
}

.spot-item {
  padding-bottom: 6px;
}

.spot-top {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.spot-time {
  font-weight: 600;
  color: #165dff;
  font-size: 13px;
}

.spot-rating {
  font-size: 12px;
  color: var(--travel-sub);
}

.spot-name {
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 4px;
}

.spot-meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--travel-sub);
}

.spot-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.spot-notes {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.7;
  color: #4e5969;
}

.transport-info {
  margin-top: 10px;
  padding: 8px 10px;
  background: #f2f3f5;
  border-radius: 8px;
  font-size: 12px;
  color: #86909c;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.day-empty {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 18px;
  background: #f7f8fa;
  border-radius: 10px;
  color: var(--travel-sub);
  font-size: 13px;
}

.day-summary {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed var(--travel-border);
  font-size: 13px;
  color: #4e5969;
}

.day-summary strong {
  color: #1d2129;
}

.day-summary p {
  margin: 6px 0 0;
  line-height: 1.8;
}

@media (max-width: 640px) {
  .day-weather {
    flex-wrap: wrap;
    gap: 4px 12px;
    padding: 8px 10px;
    margin-bottom: 14px;
    line-height: 1.6;
  }

  .spot-top {
    gap: 6px;
  }

  .spot-name {
    font-size: 15px;
  }

  .spot-meta {
    flex-direction: column;
    gap: 4px;
    line-height: 1.6;
  }

  .transport-info {
    display: flex;
    width: fit-content;
    max-width: 100%;
    line-height: 1.5;
  }

  .day-empty {
    padding: 14px;
  }

  .day-summary {
    margin-top: 12px;
    padding-top: 12px;
  }
}
</style>
